package com.binhlaig.pos.factory.rawmaterial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.*;
import java.util.*;
import static com.binhlaig.pos.factory.rawmaterial.RawReceivingBatchDtos.*;

@Service @RequiredArgsConstructor @Transactional
public class RawReceivingBatchService {
 private final JdbcTemplate db;
 private final RawMaterialService raw;
 private final RawCostingSourceService sources;

 private static void conflict(boolean bad,String message) {if(bad)throw new ResponseStatusException(HttpStatus.CONFLICT,message);}
 private static long number(Map<String,Object> row,String key) {return ((Number)row.get(key)).longValue();}
 private static void pagination(int page,int size) {if(page<0 || size<1 || size>100)throw new IllegalArgumentException("Page must be >=0 and size 1..100");}

 public JsonNode map(Authentication auth,String key,Mapping r) {
  var p=raw.owner(auth);raw.valid(r);
  return raw.retry(p.shopId(),"costing-map",key,r,()->{
   var source=sources.source(p.shopId(),r.sheetId(),r.itemId(),r.sourceVersion());
   var material=raw.row("factory_raw_materials",p.shopId(),r.materialId(),true);
   conflict(!Boolean.TRUE.equals(material.get("active")),"Active raw material required");
   conflict(!material.get("unit").equals(source.path("referenceUnit").asText()),"Costing product type and material unit do not match");
   var existing=db.queryForList("select id,material_id from factory_raw_costing_mappings where shop_id=? and item_id=?",p.shopId(),r.itemId());
   long id;
   if(!existing.isEmpty()){conflict(number(existing.getFirst(),"material_id")!=r.materialId(),"Costing item already has a different immutable material mapping");id=number(existing.getFirst(),"id");}
   else id=db.queryForObject("insert into factory_raw_costing_mappings(shop_id,sheet_id,item_id,material_id,created_by) values(?,?,?,?,?) returning id",Long.class,p.shopId(),r.sheetId(),r.itemId(),r.materialId(),p.accountId());
   return raw.tree(db.queryForObject("select row_to_json(m)::text from factory_raw_costing_mappings m where shop_id=? and id=?",String.class,p.shopId(),id));
  });
 }
 public Page<JsonNode> selectable(Authentication auth,long sheet,int page,int size) {
  long shop=raw.owner(auth).shopId();pagination(page,size);
  var s=raw.row("factory_costing_sheets",shop,sheet,false);
  conflict(!"FINALIZED".equals(s.get("status")),"Finalized costing source required");
  List<JsonNode> valid=new ArrayList<>();
  for(var item:db.queryForList("select i.id,m.id as mapping_id,m.material_id from factory_costing_items i left join factory_raw_costing_mappings m on m.shop_id=? and m.item_id=i.id where i.costing_sheet_id=? order by i.display_order,i.id",shop,sheet)) {
   try {var source=sources.source(shop,sheet,number(item,"id"),number(s,"version"));
    if(item.get("mapping_id")!=null){source.put("mappingId",number(item,"mapping_id"));source.put("materialId",number(item,"material_id"));}else source.putNull("mappingId");valid.add(source);
   }catch(IllegalArgumentException | ResponseStatusException invalid){
    // An invalid calculation is never offered as a selectable source. Concurrent source changes require reload.
    if(invalid instanceof ResponseStatusException e && e.getReason()!=null && e.getReason().contains("changed"))throw e;
   }
  }
  long start=(long)page*size;int first=(int)Math.min(start,valid.size());int end=Math.min(first+size,valid.size());
  return new PageImpl<>(valid.subList(first,end),PageRequest.of(page,size),valid.size());
 }
 private record Prepared(Map<String,Object> mapping,ObjectNode snapshot,BigDecimal unitCost) {}
 private Prepared prepare(long shop,long sheet,long sourceVersion,Line r) {
  raw.valid(r);var mapping=sources.mapping(shop,r.mappingId());
  conflict(number(mapping,"sheet_id")!=sheet,"Mapping belongs to another costing group");
  var snapshot=sources.source(shop,sheet,number(mapping,"item_id"),sourceVersion);
  var material=raw.row("factory_raw_materials",shop,number(mapping,"material_id"),true);
  conflict(!Boolean.TRUE.equals(material.get("active")),"Active raw material required");
  var unit=RawMaterialDtos.Unit.valueOf((String)material.get("unit"));
  conflict(!unit.name().equals(snapshot.path("referenceUnit").asText()),"Costing product type and material unit do not match");
  RawMaterialService.quantity(r.expectedQuantity(),unit);
  boolean arrived=r.actualQuantity()!=null;
  if(arrived!=(r.actualPackageCount()!=null) || arrived!=(r.actualPurchaseCost()!=null))throw new IllegalArgumentException("Actual package count, quantity and purchase cost must be supplied together");
  BigDecimal cost=arrived?r.actualPurchaseCost().divide(r.actualQuantity(),6,RoundingMode.HALF_EVEN):null;
  var check=new RawMaterialDtos.Save(number(mapping,"material_id"),r.supplier(),r.expectedQuantity(),arrived?r.actualQuantity():r.expectedQuantity(),arrived?cost:BigDecimal.ZERO,snapshot.path("currency").asText(),r.batch(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.varianceReason(),r.note(),null);
  RawMaterialService.validate(check,unit);
  if(r.actualPackageCount()!=null && (r.actualPackageCount().compareTo(BigDecimal.TEN.pow(21))>=0 || r.actualPackageCount().scale()!=0))throw new IllegalArgumentException("Actual package count must be a positive integer below 1e21");
  if(r.actualPurchaseCost()!=null && r.actualPurchaseCost().compareTo(BigDecimal.TEN.pow(21))>=0)throw new IllegalArgumentException("Actual purchase cost must be below 1e21");
  raw.location(shop,r.warehouseId(),r.locationId());return new Prepared(mapping,snapshot,cost);
 }
 public JsonNode create(Authentication auth,String key,Create r) {
  var p=raw.owner(auth);raw.valid(r);
  return raw.retry(p.shopId(),"batch-create",key,r,()->{
   if(r.sharedTripExpense().compareTo(BigDecimal.TEN.pow(21))>=0)throw new IllegalArgumentException("Trip expense must be below 1e21");
   var seen=new HashSet<Long>();List<Prepared> prepared=new ArrayList<>();
   for(var line:r.items()){if(!seen.add(line.mappingId()))throw new IllegalArgumentException("Duplicate selected costing item");prepared.add(prepare(p.shopId(),r.sheetId(),r.sourceVersion(),line));}
   String currency=prepared.getFirst().snapshot().path("currency").asText();
   long batch=db.queryForObject("insert into factory_raw_receiving_batches(shop_id,sheet_id,trip_reference,shared_trip_expense,currency,note,created_by) values(?,?,?,?,?,?,?) returning id",Long.class,p.shopId(),r.sheetId(),r.tripReference().trim().toUpperCase(Locale.ROOT),r.sharedTripExpense(),currency,r.note(),p.accountId());
   for(int i=0;i<r.items().size();i++) {
    var line=r.items().get(i);var value=prepared.get(i);
    db.update("insert into factory_raw_receivings(shop_id,material_id,unit,supplier,expected_quantity,actual_quantity,purchase_cost_per_unit,currency,batch,warehouse_id,location_id,received_date,expiry_date,variance_reason,note,created_by,updated_by,receiving_batch_id,costing_mapping_id,costing_source_version,costing_snapshot,actual_package_count,actual_purchase_cost) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?)",
     p.shopId(),number(value.mapping(),"material_id"),value.snapshot().path("referenceUnit").asText(),line.supplier().trim(),line.expectedQuantity(),line.actualQuantity(),value.unitCost(),currency,line.batch().trim(),line.warehouseId(),line.locationId(),line.receivedDate(),line.expiryDate(),line.varianceReason(),line.note(),p.accountId(),p.accountId(),batch,line.mappingId(),r.sourceVersion(),raw.encode(value.snapshot()),line.actualPackageCount(),line.actualPurchaseCost());
   }
   return get(auth,batch);
  });
 }
 public JsonNode get(Authentication auth,long id) {
  long shop=raw.owner(auth).shopId();raw.row("factory_raw_receiving_batches",shop,id,false);
  var result=(ObjectNode)raw.tree(db.queryForObject("select row_to_json(b)::text from (select b.*,coalesce((select jsonb_agg(to_jsonb(r) order by r.id) from factory_raw_receivings r where r.shop_id=b.shop_id and r.receiving_batch_id=b.id),'[]'::jsonb) as items, (select count(*) from factory_raw_receivings r where r.shop_id=b.shop_id and r.receiving_batch_id=b.id and r.status='CONFIRMED') as confirmed_items, (select coalesce(sum(r.actual_purchase_cost),0) from factory_raw_receivings r where r.shop_id=b.shop_id and r.receiving_batch_id=b.id and r.status='CONFIRMED') as confirmed_purchase_cost from factory_raw_receiving_batches b where b.shop_id=? and b.id=?) b",String.class,shop,id));
  BigDecimal expense=result.path("confirmed_items").asInt()>0?result.path("shared_trip_expense").decimalValue():BigDecimal.ZERO;
  result.put("recognized_trip_expense",expense);result.put("confirmed_actual_cost",result.path("confirmed_purchase_cost").decimalValue().add(expense));return raw.tree(raw.encode(result));
 }
 public Page<JsonNode> history(Authentication auth,int page,int size) {
  long shop=raw.owner(auth).shopId();pagination(page,size);
  long total=db.queryForObject("select count(*) from factory_raw_receiving_batches where shop_id=?",Long.class,shop);
  var rows=db.queryForList("select row_to_json(b)::text as body from factory_raw_receiving_batches b where shop_id=? order by id desc limit ? offset ?",shop,size,(long)page*size);
  return new PageImpl<>(rows.stream().map(r->raw.tree((String)r.get("body"))).toList(),PageRequest.of(page,size),total);
 }
 public JsonNode update(Authentication auth,long batch,long receiving,Update r) {
  var p=raw.owner(auth);raw.valid(r);raw.lock(p.shopId());
  var header=raw.row("factory_raw_receiving_batches",p.shopId(),batch,true);RawMaterialService.version(header,r.batchVersion());
  var old=raw.draft(p.shopId(),receiving,r.version());belongs(old,batch);
  conflict(number(old,"costing_mapping_id")!=r.item().mappingId(),"Receiving source mapping is immutable");
  var value=prepare(p.shopId(),number(header,"sheet_id"),r.sourceVersion(),r.item());var line=r.item();
  db.update("update factory_raw_receivings set supplier=?,expected_quantity=?,actual_quantity=?,purchase_cost_per_unit=?,batch=?,warehouse_id=?,location_id=?,received_date=?,expiry_date=?,variance_reason=?,note=?,costing_source_version=?,costing_snapshot=?::jsonb,actual_package_count=?,actual_purchase_cost=?,version=version+1,updated_at=now(),updated_by=? where shop_id=? and id=?",
   line.supplier().trim(),line.expectedQuantity(),line.actualQuantity(),value.unitCost(),line.batch().trim(),line.warehouseId(),line.locationId(),line.receivedDate(),line.expiryDate(),line.varianceReason(),line.note(),r.sourceVersion(),raw.encode(value.snapshot()),line.actualPackageCount(),line.actualPurchaseCost(),p.accountId(),p.shopId(),receiving);
  return get(auth,batch);
 }
 private static void belongs(Map<String,Object> receipt,long batch) {conflict(receipt.get("receiving_batch_id")==null || number(receipt,"receiving_batch_id")!=batch,"Receipt does not belong to this receiving batch");}
 public JsonNode transition(Authentication auth,long batch,String key,Selection r,boolean confirm) {
  var p=raw.owner(auth);raw.valid(r);
  return raw.retry(p.shopId(),(confirm?"batch-confirm:":"batch-cancel:")+batch,key,r,()->{
   var header=raw.row("factory_raw_receiving_batches",p.shopId(),batch,true);RawMaterialService.version(header,r.batchVersion());
   var seen=new HashSet<Long>();
   for(var item:r.items()) {if(!seen.add(item.receivingId()))throw new IllegalArgumentException("Duplicate receiving item");var receipt=raw.row("factory_raw_receivings",p.shopId(),item.receivingId(),true);belongs(receipt,batch);}
   for(var item:r.items()) {
    var version=new RawMaterialDtos.Version(item.version());
    if(confirm)raw.confirm(auth,item.receivingId(),"batch:"+batch+":"+item.receivingId()+":"+item.version(),version);
    else raw.cancel(auth,item.receivingId(),version);
   }
   return get(auth,batch);
  });
 }
}
