package com.binhlaig.pos.factory.production;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static com.binhlaig.pos.factory.production.ProductionDtos.*;

@Service @RequiredArgsConstructor @Transactional
public class ProductionService {
 private final JdbcTemplate db;
 private final ObjectMapper json;
 private final UserRepository users;
 private final ShopRepository shops;
 private AccountPrincipal owner(Authentication auth) {
  var p=AccountPrincipal.require(auth);
  if(p.requireUser(users).getRole()!=Role.ADMIN || auth.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("ROLE_ADMIN"))
   || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->error(HttpStatus.FORBIDDEN,"Shop unavailable")).getBusinessType()))
   throw error(HttpStatus.FORBIDDEN,"Factory owner required");
  return p;
 }
 private static ResponseStatusException error(HttpStatus s,String m){return new ResponseStatusException(s,m);}
 private static void conflict(boolean condition,String m){if(condition)throw error(HttpStatus.CONFLICT,m);}
 private void lock(long shop){db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop);}
 private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("Invalid production request",e);}}
 private ObjectNode tree(String value){try{return (ObjectNode)json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value);}catch(Exception e){throw new IllegalStateException("Invalid stored production JSON",e);}}
 private JsonNode retry(long shop,String operation,String key,Object payload,Supplier<JsonNode> action) {
  if(key==null || !key.matches("[A-Za-z0-9._:-]{8,128}"))throw new IllegalArgumentException("Idempotency-Key required: 8..128 ASCII letters, digits, . _ : -");
  lock(shop);String body=encode(payload);
  var previous=db.queryForList("select payload::text,response::text from factory_production_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
  if(!previous.isEmpty()) {
   conflict(!tree((String)previous.getFirst().get("payload")).equals(tree(body)),"Idempotency key reused with different payload");
   return tree((String)previous.getFirst().get("response"));
  }
  var result=action.get();
  db.update("insert into factory_production_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,body,encode(result));return result;
 }
 private void location(long shop,long warehouse,long location) {
  if(db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.shop_id=l.shop_id and w.id=l.warehouse_id where l.shop_id=? and l.warehouse_id=? and l.id=? and l.active and w.active for share of l,w",shop,warehouse,location).isEmpty())
   throw error(HttpStatus.NOT_FOUND,"Active same-shop warehouse and location required");
 }
 private ObjectNode source(long shop,Save r) {
  var rows=db.query("select row_to_json(r)::text from factory_receivings r join factory_bulk_receipt_details d on d.shop_id=r.shop_id and d.receiving_id=r.id where r.shop_id=? and r.sheet_id=? and r.item_id=? and r.source_version=? and r.warehouse_id=? and r.location_id=? and r.normalized_batch=upper(trim(?)) and r.stock_kind='BULK' and r.status='CONFIRMED' for share of r",
   (rs,n)->tree(rs.getString(1)),shop,r.costingSheetId(),r.costingItemId(),r.sourceVersion(),r.warehouseId(),r.locationId(),r.sourceBatch());
  if(rows.isEmpty())throw error(HttpStatus.NOT_FOUND,"Confirmed same-shop Bulk inventory source not found");
  return rows.getFirst();
 }
 private ObjectNode row(long shop,long id,boolean locked) {
  var rows=db.query("select row_to_json(p)::text from factory_productions p where shop_id=? and id=?"+(locked?" for update":""),(rs,n)->tree(rs.getString(1)),shop,id);
  if(rows.isEmpty())throw error(HttpStatus.NOT_FOUND,"Production not found");return rows.getFirst();
 }
 private ObjectNode response(ObjectNode row) {
  var result=json.createObjectNode();
  row.fields().forEachRemaining(e->{String[] parts=e.getKey().split("_");StringBuilder name=new StringBuilder(parts[0]);
   for(int n=1;n<parts.length;n++)name.append(Character.toUpperCase(parts[n].charAt(0))).append(parts[n].substring(1));
   if(e.getKey().endsWith("_at") && !e.getValue().isNull())result.put(name.toString(),OffsetDateTime.parse(e.getValue().asText()).toInstant().toString());
   else result.set(name.toString(),e.getValue());});
  result.set("costingSheetId",result.remove("sheetId"));result.set("costingItemId",result.remove("itemId"));result.remove("normalizedBatch");
  // Exact strings are stable across browsers with different numeric precision.
  for(String field:List.of("bulkPackageCount","consumedBaseQuantity","expectedOutputQuantity","outputPackageBaseQuantity","actualOutputQuantity","actualWasteQuantity","variance"))
   if(result.hasNonNull(field))result.put(field,result.path(field).decimalValue().stripTrailingZeros().toPlainString());
  result.put("baseUnit",row.path("snapshot").path("bulk").path("baseUnit").asText());return result;
 }
 private static void text(String value,int max,boolean required) {
  if(required && (value==null || value.isBlank()) || value!=null && value.length()>max)throw new IllegalArgumentException("Invalid production text, max "+max);
 }
 private static String batch(String value){return value.strip().toUpperCase(Locale.ROOT);}
 private void fields(Save r) {
  if(r.costingSheetId()==null || r.costingSheetId()<=0 || r.costingItemId()==null || r.costingItemId()<=0 || r.sourceVersion()==null || r.sourceVersion()<0 || r.warehouseId()==null || r.locationId()==null)
   throw new IllegalArgumentException("Production source identity required");
  text(r.sourceBatch(),100,true);text(r.outputBatch(),100,true);text(r.varianceReason(),500,false);text(r.responsibleName(),200,false);text(r.note(),2000,false);
  if(r.productionDate()==null || r.productionDate().isBefore(LocalDate.of(1900,1,1)) || r.productionDate().isAfter(LocalDate.of(9999,12,31)))throw new IllegalArgumentException("Invalid production date");
 }
 private void draft(ObjectNode r,Long version) {
  conflict(!"DRAFT".equals(r.path("status").asText()),"Only draft productions may change");
  conflict(version==null || version<0 || version!=r.path("version").asLong(),"Production changed; reload before retrying");
 }
 public JsonNode create(Authentication a,String key,Save r) {
  var p=owner(a);return retry(p.shopId(),"CREATE",key,r,()->{
   fields(r);location(p.shopId(),r.warehouseId(),r.locationId());var source=source(p.shopId(),r);var snapshot=source.path("snapshot");
   var c=ProductionCalculation.calculate(json,snapshot,r,false);
   Long id=db.queryForObject("insert into factory_productions(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,source_batch,source_receiving_id,snapshot,barcode,bulk_package_count,consumed_base_quantity,expected_output_quantity,output_package_base_quantity,actual_output_quantity,actual_waste_quantity,variance_reason,output_batch,production_date,responsible_name,note,currency,sale_unit,created_by,updated_by) values(?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",Long.class,
    p.shopId(),r.costingSheetId(),r.costingItemId(),r.sourceVersion(),r.warehouseId(),r.locationId(),batch(r.sourceBatch()),source.path("id").asLong(),encode(snapshot),source.path("barcode").asText(),r.bulkPackageCount().setScale(0),c.consumed(),c.expected(),c.packageBase(),whole(r.actualOutputQuantity()),r.actualWasteQuantity(),r.varianceReason(),r.outputBatch().strip(),r.productionDate(),r.responsibleName(),r.note(),source.path("currency").asText(),snapshot.path("saleUnit").asText(),p.accountId(),p.accountId());
   return response(row(p.shopId(),id,false));
  });
 }
 private static BigDecimal whole(BigDecimal n){return n==null?null:n.setScale(0);}
 public JsonNode get(Authentication a,long id){return response(row(owner(a).shopId(),id,false));}
 private void identity(ObjectNode old,Save r) {
  conflict(old.path("sheet_id").asLong()!=r.costingSheetId() || old.path("item_id").asLong()!=r.costingItemId() || old.path("source_version").asLong()!=r.sourceVersion()
   || old.path("warehouse_id").asLong()!=r.warehouseId() || old.path("location_id").asLong()!=r.locationId() || !old.path("source_batch").asText().equals(batch(r.sourceBatch())),"Production source identity cannot change; create a new draft");
 }
 public JsonNode update(Authentication a,long id,Save r) {
  var p=owner(a);lock(p.shopId());fields(r);var old=row(p.shopId(),id,true);draft(old,r.version());identity(old,r);
  location(p.shopId(),r.warehouseId(),r.locationId());var c=ProductionCalculation.calculate(json,old.path("snapshot"),r,false);
  int changed=db.update("update factory_productions set bulk_package_count=?,consumed_base_quantity=?,expected_output_quantity=?,actual_output_quantity=?,actual_waste_quantity=?,variance_reason=?,output_batch=?,production_date=?,responsible_name=?,note=?,updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=? and version=?",
   r.bulkPackageCount().setScale(0),c.consumed(),c.expected(),whole(r.actualOutputQuantity()),r.actualWasteQuantity(),r.varianceReason(),r.outputBatch().strip(),r.productionDate(),r.responsibleName(),r.note(),p.accountId(),p.shopId(),id,r.version());
  conflict(changed!=1,"Production changed; reload");return response(row(p.shopId(),id,false));
 }
 private Save saved(ObjectNode r) {
  return new Save(r.path("sheet_id").asLong(),r.path("item_id").asLong(),r.path("source_version").asLong(),r.path("warehouse_id").asLong(),r.path("location_id").asLong(),r.path("source_batch").asText(),r.path("bulk_package_count").decimalValue(),
   r.path("actual_output_quantity").isNull()?null:r.path("actual_output_quantity").decimalValue(),r.path("actual_waste_quantity").isNull()?null:r.path("actual_waste_quantity").decimalValue(),r.path("variance_reason").asText(null),r.path("output_batch").asText(),LocalDate.parse(r.path("production_date").asText()),r.path("responsible_name").asText(null),r.path("note").asText(null),r.path("version").asLong());
 }
 public JsonNode confirm(Authentication a,long id,String key,Version request) {
  var p=owner(a);return retry(p.shopId(),"CONFIRM",key,Map.of("id",id,"version",request.version()),()->{
   var r=row(p.shopId(),id,true);draft(r,request.version());var inputs=saved(r);location(p.shopId(),inputs.warehouseId(),inputs.locationId());
   var source=source(p.shopId(),inputs);conflict(!source.path("snapshot").equals(r.path("snapshot")) || source.path("id").asLong()!=r.path("source_receiving_id").asLong(),"Production source snapshot changed");
   var c=ProductionCalculation.calculate(json,r.path("snapshot"),inputs,true);
   conflict(c.consumed().compareTo(r.path("consumed_base_quantity").decimalValue())!=0 || c.expected().compareTo(r.path("expected_output_quantity").decimalValue())!=0 || c.packageBase().compareTo(r.path("output_package_base_quantity").decimalValue())!=0,"Production calculation changed");
   var keyArgs=new Object[]{p.shopId(),inputs.costingItemId(),inputs.sourceVersion(),inputs.warehouseId(),inputs.locationId(),batch(inputs.sourceBatch())};
   var balances=db.queryForList("select * from factory_bulk_balances where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=? for update",keyArgs);
   conflict(balances.isEmpty() || ((BigDecimal)balances.getFirst().get("quantity")).compareTo(c.consumed())<0,"Insufficient Bulk stock");
   var balance=balances.getFirst();var bulk=r.path("snapshot").path("bulk");
   conflict(((Number)balance.get("sheet_id")).longValue()!=inputs.costingSheetId() || !balance.get("currency").equals(r.path("currency").asText())
    || !balance.get("package_unit").equals(bulk.path("packageUnit").asText()) || !balance.get("base_unit").equals(bulk.path("baseUnit").asText())
    || ((BigDecimal)balance.get("quantity_per_package")).compareTo(new BigDecimal(bulk.path("quantityPerPackage").asText()))!=0,"Bulk stock conversion mismatch");
   db.update("update factory_bulk_balances set quantity=quantity-? where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=?",c.consumed(),p.shopId(),inputs.costingItemId(),inputs.sourceVersion(),inputs.warehouseId(),inputs.locationId(),batch(inputs.sourceBatch()));
   db.update("insert into factory_production_consumptions(shop_id,production_id,quantity,created_by) values(?,?,?,?)",p.shopId(),id,c.consumed(),p.accountId());
   int changed=db.update("insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) values(?,?,?,?,?,?,?,?,?,?) on conflict(shop_id,item_id,source_version,warehouse_id,location_id,batch) do update set quantity=factory_finished_balances.quantity+excluded.quantity where factory_finished_balances.currency=excluded.currency and factory_finished_balances.sale_unit=excluded.sale_unit",
    p.shopId(),inputs.costingSheetId(),inputs.costingItemId(),inputs.sourceVersion(),inputs.warehouseId(),inputs.locationId(),r.path("normalized_batch").asText(),r.path("currency").asText(),r.path("sale_unit").asText(),inputs.actualOutputQuantity());
   conflict(changed!=1,"Finished stock currency or unit mismatch");
   db.update("insert into factory_production_outputs(shop_id,production_id,quantity,created_by) values(?,?,?,?)",p.shopId(),id,inputs.actualOutputQuantity(),p.accountId());
   db.update("update factory_productions set status='CONFIRMED',confirmed_by=?,confirmed_at=now(),updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.accountId(),p.shopId(),id);
   return response(row(p.shopId(),id,false));
  });
 }
 public JsonNode cancel(Authentication a,long id,Version request) {
  var p=owner(a);lock(p.shopId());var r=row(p.shopId(),id,true);draft(r,request.version());
  db.update("update factory_productions set status='CANCELLED',updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.shopId(),id);return response(row(p.shopId(),id,false));
 }
 public Page<JsonNode> history(Authentication a,int page,int size,Status status,LocalDate from,LocalDate to,String barcode,String outputBatch) {
  long shop=owner(a).shopId();if(page<0 || size<1 || size>100 || from!=null && to!=null && from.isAfter(to))throw new IllegalArgumentException("Invalid pagination/date range");
  text(barcode,100,false);text(outputBatch,100,false);String where=" where shop_id=?";List<Object> args=new ArrayList<>(List.of(shop));
  if(status!=null){where+=" and status=?";args.add(status.name());}if(from!=null){where+=" and production_date>=?";args.add(from);}if(to!=null){where+=" and production_date<=?";args.add(to);}
  if(barcode!=null && !barcode.isBlank()){where+=" and strpos(upper(barcode),upper(?))>0";args.add(barcode);}
  if(outputBatch!=null && !outputBatch.isBlank()){where+=" and strpos(normalized_batch,upper(trim(?)))>0";args.add(outputBatch);}
  long total=db.queryForObject("select count(*) from factory_productions"+where,Long.class,args.toArray());args.add(size);args.add((long)page*size);
  var rows=db.query("select row_to_json(p)::text from factory_productions p"+where+" order by production_date desc,id desc limit ? offset ?",(rs,n)->(JsonNode)response(tree(rs.getString(1))),args.toArray());
  return new PageImpl<>(rows,PageRequest.of(page,size),total);
 }
}
