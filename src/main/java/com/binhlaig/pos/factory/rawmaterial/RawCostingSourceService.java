package com.binhlaig.pos.factory.rawmaterial;

import com.binhlaig.pos.factory.costing.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.Map;

/** Source identities are explicit, tenant-scoped foreign keys, never names or barcodes. */
@Service @RequiredArgsConstructor
public class RawCostingSourceService {
 private final JdbcTemplate db;
 private final ObjectMapper json;
 private final CostingCalculator calculator;

 public ObjectNode source(long shop,long sheet,long item,Long version) {
  return source(shop,sheet,item,version,true);
 }
 private ObjectNode source(long shop,long sheet,long item,Long version,boolean newSelection) {
  var sheets=db.queryForList("select * from factory_costing_sheets where shop_id=? and id=? for share",shop,sheet);
  if(sheets.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Costing source not found");
  var s=sheets.getFirst();
  if(!"FINALIZED".equals(s.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"Finalized costing source required");
  long current=((Number)s.get("version")).longValue();
  if(version==null || version!=current) {
   if(newSelection || version==null || version<0 || version>current)
    throw new ResponseStatusException(HttpStatus.CONFLICT,"Costing source changed; reload before receiving");
   long revisions=db.queryForObject(
    "select count(*) from factory_costing_archive_versions where shop_id=? and sheet_id=? and version>? and version<=?",Long.class,shop,sheet,version,current);
   if(revisions!=current-version) throw new ResponseStatusException(HttpStatus.CONFLICT,"Costing source changed; reload before receiving");
  }
  var items=db.queryForList("select id,client_item_id,inputs::text,snapshot::text,archived from factory_costing_items where costing_sheet_id=? and id=?",sheet,item);
  if(items.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Costing source item not found");
  var i=items.getFirst();
  if(newSelection && (Boolean.TRUE.equals(s.get("archived")) || Boolean.TRUE.equals(i.get("archived"))))
   throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Costing source is archived; select an active source");
  try {
   var input=json.readValue((String)i.get("inputs"),CostingInput.class);
   var stored=i.get("snapshot")==null?null:json.readValue((String)i.get("snapshot"),CostingCalculator.Result.class);
   var calculated=calculator.calculate(input);
   if(stored==null || !stored.ready() || !calculated.ready() || stored.values()==null
      || !equivalent(stored.values(),calculated.values()) || ((Number)s.get("calculation_version")).intValue()!=CostingCalculator.VERSION)
    throw new ResponseStatusException(HttpStatus.CONFLICT,"Valid complete costing snapshot required");
   var unit=switch(input.productType()) {case WEIGHT -> RawMaterialDtos.Unit.KG;case VOLUME -> RawMaterialDtos.Unit.L;default -> RawMaterialDtos.Unit.PCS;};
   BigDecimal reference=unit==RawMaterialDtos.Unit.PCS?input.containers().multiply(input.unitsPerContainer()):input.weightKg();
   // Reference quantities are calculations, not inventory limits or production-adjusted receipts.
   if(reference.signum()<=0)throw new ResponseStatusException(HttpStatus.CONFLICT,"Positive costing reference quantity required");
   ObjectNode snapshot=json.createObjectNode();
   snapshot.put("sheetId",sheet).put("itemId",item).put("clientItemId",(String)i.get("client_item_id"))
     .put("sheetTitle",(String)s.get("title")).put("sourceVersion",version).put("currency",(String)s.get("currency_code"))
     .put("calculationVersion",((Number)s.get("calculation_version")).intValue()).put("referenceUnit",unit.name()).put("referenceQuantity",reference);
   snapshot.set("inputs",json.valueToTree(input));snapshot.set("calculation",json.valueToTree(stored));return snapshot;
  } catch(com.fasterxml.jackson.core.JsonProcessingException e) {throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid stored costing source",e);}
 }
 private boolean equivalent(Map<String,BigDecimal> stored,Map<String,BigDecimal> actual) {
  if(!stored.keySet().equals(actual.keySet()))return false;
  for(var key:stored.keySet()) {var a=stored.get(key);var b=actual.get(key);if(a==null?b!=null:b==null || a.compareTo(b)!=0)return false;}return true;
 }
 public Map<String,Object> mapping(long shop,long id) {
  var rows=db.queryForList("select * from factory_raw_costing_mappings where shop_id=? and id=?",shop,id);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Costing/material mapping not found");return rows.getFirst();
 }
 private Map<String,Object> standaloneReference(long shop,long receiving) {
  var rows=db.queryForList("select c.*,m.sheet_id,m.item_id from factory_raw_receiving_costing_references c join factory_raw_costing_mappings m on m.shop_id=c.shop_id and m.id=c.mapping_id where c.shop_id=? and c.receiving_id=?",shop,receiving);
  return rows.isEmpty()?null:rows.getFirst();
 }
 private ObjectNode standaloneSnapshot(ObjectNode source) {
  var snapshot=source.deepCopy();var input=source.path("inputs");var values=source.path("calculation").path("values");
  snapshot.set("productName",input.path("product"));snapshot.set("productType",input.path("productType"));
  snapshot.set("packageSize",input.path("packGrams"));
  snapshot.put("packageSizeUnit",switch(source.path("referenceUnit").asText()){case "KG" -> "g";case "L" -> "ml";default -> "PCS";});
  snapshot.set("unitCost",values.path("costPerUnit"));snapshot.put("unitCostBasis","finished-sale-unit");
  snapshot.set("sellingPrice",values.path("price"));snapshot.set("estimatedLoss",input.path("lossKg"));
  snapshot.put("estimatedLossUnit",source.path("referenceUnit").asText());
  var expenses=json.createObjectNode();expenses.set("processing",input.path("processing"));expenses.set("packagingCost",values.path("packagingCost"));snapshot.set("allocatedExpenses",expenses);
  return snapshot;
 }
 public void saveStandalone(long shop,long actor,long receiving,RawMaterialDtos.Save r) {
  var existing=standaloneReference(shop,receiving);
  boolean supplied=r.costingSheetId()!=null || r.costingItemId()!=null || r.costingSourceVersion()!=null;
  if(!supplied && existing==null)return;
  if(supplied && (r.costingSheetId()==null || r.costingItemId()==null || r.costingSourceVersion()==null))
   throw new IllegalArgumentException("costingSheetId, costingItemId and costingSourceVersion must be supplied together");
  long sheet=supplied?r.costingSheetId():((Number)existing.get("sheet_id")).longValue();
  long item=supplied?r.costingItemId():((Number)existing.get("item_id")).longValue();
  long version=supplied?r.costingSourceVersion():((Number)existing.get("source_version")).longValue();
  if(existing!=null && (((Number)existing.get("sheet_id")).longValue()!=sheet || ((Number)existing.get("item_id")).longValue()!=item || ((Number)existing.get("material_id")).longValue()!=r.materialId()))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Receiving costing/material identity is immutable; create a new draft for another source");
  var snapshot=standaloneSnapshot(source(shop,sheet,item,version));
  String unit=db.queryForObject("select unit from factory_raw_materials where shop_id=? and id=?",String.class,shop,r.materialId());
  if(!snapshot.path("referenceUnit").asText().equals(unit))throw new ResponseStatusException(HttpStatus.CONFLICT,"Costing product type and material unit do not match");
  if(!snapshot.path("currency").asText().equals(r.currency()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Receiving currency must match the costing reference");
  var mappings=db.queryForList("select id,material_id from factory_raw_costing_mappings where shop_id=? and item_id=?",shop,item);
  long mapping;
  if(mappings.isEmpty())mapping=db.queryForObject("insert into factory_raw_costing_mappings(shop_id,sheet_id,item_id,material_id,created_by) values(?,?,?,?,?) returning id",Long.class,shop,sheet,item,r.materialId(),actor);
  else {
   if(((Number)mappings.getFirst().get("material_id")).longValue()!=r.materialId())throw new ResponseStatusException(HttpStatus.CONFLICT,"Costing item already has a different immutable material mapping");
   mapping=((Number)mappings.getFirst().get("id")).longValue();
  }
  try {db.update("insert into factory_raw_receiving_costing_references(shop_id,receiving_id,material_id,mapping_id,source_version,snapshot) values(?,?,?,?,?,?::jsonb) on conflict(shop_id,receiving_id) do update set source_version=excluded.source_version,snapshot=excluded.snapshot",shop,receiving,r.materialId(),mapping,version,json.writeValueAsString(snapshot));}
  catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
 }
 /** A uniform response for standalone and existing batch references; null for legacy manual receipts. */
 public JsonNode referenceResponse(long shop,long receiving) {
  String body=db.queryForObject("select (select jsonb_build_object('costingSheetId',m.sheet_id,'costingItemId',m.item_id,'costingSourceVersion',c.source_version,'materialId',c.material_id,'mappingId',c.mapping_id,'snapshot',c.snapshot) from (select mapping_id,source_version,material_id,snapshot from factory_raw_receiving_costing_references where shop_id=r.shop_id and receiving_id=r.id union all select r.costing_mapping_id,r.costing_source_version,r.material_id,r.costing_snapshot where r.costing_mapping_id is not null) c join factory_raw_costing_mappings m on m.shop_id=r.shop_id and m.id=c.mapping_id)::text from factory_raw_receivings r where r.shop_id=? and r.id=?",String.class,shop,receiving);
  try{return body==null?json.nullNode():json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
 }
 public void confirm(long shop,Map<String,Object> receipt) {
  boolean batch=receipt.get("costing_mapping_id")!=null;
  var reference=batch?null:standaloneReference(shop,((Number)receipt.get("id")).longValue());
  if(!batch && reference==null)return;
  var mapping=mapping(shop,((Number)(batch?receipt.get("costing_mapping_id"):reference.get("mapping_id"))).longValue());
  var snapshot=source(shop,((Number)mapping.get("sheet_id")).longValue(),((Number)mapping.get("item_id")).longValue(),((Number)(batch?receipt.get("costing_source_version"):reference.get("source_version"))).longValue(),false);
  if(!batch)snapshot=standaloneSnapshot(snapshot);
  try {
   boolean same=Boolean.TRUE.equals(db.queryForObject("select ?::jsonb = ?::jsonb",Boolean.class,json.writeValueAsString(snapshot),(batch?receipt.get("costing_snapshot"):reference.get("snapshot")).toString()));
   if(!same)throw new ResponseStatusException(HttpStatus.CONFLICT,"Costing snapshot changed; refresh the draft item");
  }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
  if(batch && (receipt.get("actual_quantity")==null || receipt.get("actual_package_count")==null || receipt.get("actual_purchase_cost")==null))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Record arrived package count, accepted quantity and purchase cost before confirmation");
 }
}
