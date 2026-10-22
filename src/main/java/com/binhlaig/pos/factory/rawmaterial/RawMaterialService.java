package com.binhlaig.pos.factory.rawmaterial;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import com.fasterxml.jackson.databind.*;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import static com.binhlaig.pos.factory.rawmaterial.RawMaterialDtos.*;

/** Raw inventory never posts to finished inventory. All writes use the shared JDBC/JPA transaction. */
@Service @RequiredArgsConstructor @Transactional
public class RawMaterialService {
 private final JdbcTemplate db;
 private final ObjectMapper json;
 private final UserRepository users;
 private final ShopRepository shops;
 private final Validator validator;
 private final RawCostingSourceService sources;

 AccountPrincipal owner(Authentication auth) {
  var p=AccountPrincipal.require(auth);
  if(p.requireUser(users).getRole()!=Role.ADMIN || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
      || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->error(HttpStatus.FORBIDDEN,"Shop unavailable")).getBusinessType()))
   throw error(HttpStatus.FORBIDDEN,"Factory owner required");
  return p;
 }
 private static ResponseStatusException error(HttpStatus status,String message) {return new ResponseStatusException(status,message);}
 private static void conflict(boolean bad,String message) {if(bad) throw error(HttpStatus.CONFLICT,message);}
 void valid(Object request) {var errors=validator.validate(request);if(!errors.isEmpty()) throw new IllegalArgumentException(errors.iterator().next().getPropertyPath()+": "+errors.iterator().next().getMessage());}
 void lock(long shop) {db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop);}
 String encode(Object value) {try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("Invalid JSON",e);}}
 JsonNode tree(String value) {try{return canonical(json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value));}catch(Exception e){throw new IllegalStateException("Invalid stored JSON",e);}}
 // JSONB may render 60.000 as 60 on replay. Normalize numbers without using double precision.
 private JsonNode canonical(JsonNode node) {
  if(node.isNumber() && node.decimalValue().stripTrailingZeros().scale()<=0) return com.fasterxml.jackson.databind.node.BigIntegerNode.valueOf(node.decimalValue().toBigIntegerExact());
  if(node.isObject()) {var object=(com.fasterxml.jackson.databind.node.ObjectNode)node;var names=new ArrayList<String>();object.fieldNames().forEachRemaining(names::add);for(var name:names)object.set(name,canonical(object.get(name)));}
  if(node.isArray()) {var array=(com.fasterxml.jackson.databind.node.ArrayNode)node;for(int i=0;i<array.size();i++)array.set(i,canonical(array.get(i)));}
  return node;
 }
 JsonNode retry(long shop,String operation,String key,Object payload,Supplier<JsonNode> action) {
  if(key==null || !key.matches("[A-Za-z0-9._:-]{8,128}")) throw new IllegalArgumentException("Idempotency-Key must contain 8..128 ASCII letters, digits, . _ : -");
  lock(shop);String body=encode(payload);
  var rows=db.queryForList("select payload::text,response::text from factory_raw_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
  if(!rows.isEmpty()) {var row=rows.getFirst();conflict(!tree((String)row.get("payload")).equals(tree(body)),"Idempotency key reused with different payload");return tree((String)row.get("response"));}
  var result=action.get();
  db.update("insert into factory_raw_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,body,encode(result));return result;
 }
 Map<String,Object> row(String table,long shop,long id,boolean locked) {
  var rows=db.queryForList("select * from "+table+" where shop_id=? and id=?"+(locked?" for update":""),shop,id);
  if(rows.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Raw material or receiving not found");return rows.getFirst();
 }
 private JsonNode receipt(long shop,long id) {
  // Hold the parent row while reading its separate reference so GET reconciliation cannot mix draft versions.
  var rows=db.queryForList("select row_to_json(r)::text as body from (select r.*, actual_quantity-expected_quantity as difference, coalesce(actual_purchase_cost,actual_quantity*purchase_cost_per_unit) as purchase_value, (select id from factory_raw_lots l where l.shop_id=r.shop_id and l.receiving_id=r.id) as lot_id from factory_raw_receivings r where shop_id=? and id=? for share of r) r",shop,id);
  if(rows.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Raw receiving not found");
  var result=(com.fasterxml.jackson.databind.node.ObjectNode)tree((String)rows.getFirst().get("body"));
  result.set("costingReference",sources.referenceResponse(shop,id));return tree(encode(result));
 }
 public JsonNode get(Authentication auth,long id) {return receipt(owner(auth).shopId(),id);}
 public Map<String,Object> material(Authentication auth,long id) {return row("factory_raw_materials",owner(auth).shopId(),id,false);}
 public Map<String,Object> saveMaterial(Authentication auth,Long id,Material r) {
  var p=owner(auth);valid(r);lock(p.shopId());
  if(id==null) {id=db.queryForObject("insert into factory_raw_materials(shop_id,name,unit,active) values(?,?,?,?) returning id",Long.class,p.shopId(),r.name().trim(),r.unit().name(),r.active());}
  else {var old=row("factory_raw_materials",p.shopId(),id,true);version(old,r.version());
   conflict(!old.get("unit").equals(r.unit().name()),"Material unit is immutable; create another material");
   db.update("update factory_raw_materials set name=?,active=?,version=version+1 where shop_id=? and id=?",r.name().trim(),r.active(),p.shopId(),id);}
  return row("factory_raw_materials",p.shopId(),id,false);
 }
 void location(long shop,long warehouse,long location) {
  var rows=db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.shop_id=l.shop_id and w.id=l.warehouse_id where l.shop_id=? and l.warehouse_id=? and l.id=? and l.active and w.active for share of l,w",shop,warehouse,location);
  if(rows.isEmpty()) throw new IllegalArgumentException("Active warehouse and storage location required");
 }
 static void quantity(BigDecimal q,Unit unit) {
  if(q==null || q.signum()<=0 || q.compareTo(BigDecimal.TEN.pow(21))>=0 || q.scale()>3 || (unit==Unit.PCS && q.stripTrailingZeros().scale()>0))
   throw new IllegalArgumentException("Quantity must be positive, below 1e21, with up to 3 decimals; PCS requires integers");
 }
 static void validate(Save r,Unit unit) {
  quantity(r.expectedQuantity(),unit);quantity(r.actualQuantity(),unit);
  if(r.actualQuantity().compareTo(r.expectedQuantity())!=0 && (r.varianceReason()==null || r.varianceReason().isBlank())) throw new IllegalArgumentException("Variance reason required");
  if(r.receivedDate()==null || r.receivedDate().isBefore(LocalDate.of(1900,1,1)) || r.receivedDate().isAfter(LocalDate.of(9999,12,31))
   || r.expiryDate()!=null && (r.expiryDate().isBefore(r.receivedDate()) || r.expiryDate().isAfter(LocalDate.of(9999,12,31)))) throw new IllegalArgumentException("Invalid received/expiry date");
  if(r.purchaseCostPerUnit()==null || r.purchaseCostPerUnit().signum()<0 || r.purchaseCostPerUnit().compareTo(BigDecimal.TEN.pow(21))>=0 || r.purchaseCostPerUnit().scale()>6) throw new IllegalArgumentException("Invalid purchase cost");
 }
 private Unit check(long shop,Save r) {
  valid(r);var m=row("factory_raw_materials",shop,r.materialId(),true);
  conflict(!Boolean.TRUE.equals(m.get("active")),"Active raw material required");
  var unit=Unit.valueOf((String)m.get("unit"));validate(r,unit);location(shop,r.warehouseId(),r.locationId());return unit;
 }
 public JsonNode create(Authentication auth,String key,Save r) {
  var p=owner(auth);return retry(p.shopId(),"create",key,r,()->{
   var unit=check(p.shopId(),r);
   long id=db.queryForObject("insert into factory_raw_receivings(shop_id,material_id,unit,supplier,expected_quantity,actual_quantity,purchase_cost_per_unit,currency,batch,warehouse_id,location_id,received_date,expiry_date,variance_reason,note,created_by,updated_by) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",Long.class,
    p.shopId(),r.materialId(),unit.name(),r.supplier().trim(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch().trim(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.varianceReason(),r.note(),p.accountId(),p.accountId());
   sources.saveStandalone(p.shopId(),p.accountId(),id,r);return receipt(p.shopId(),id);
  });
 }
 static void version(Map<String,Object> row,Long version) {conflict(version==null || !version.equals(((Number)row.get("version")).longValue()),"Receiving or material changed; reload and retry");}
 Map<String,Object> draft(long shop,long id,Long expected) {var r=row("factory_raw_receivings",shop,id,true);conflict(!"DRAFT".equals(r.get("status")),"Only draft receipts can change");version(r,expected);return r;}
 public JsonNode update(Authentication auth,long id,Save r) {
  var p=owner(auth);valid(r);lock(p.shopId());var old=draft(p.shopId(),id,r.version());
  conflict(old.get("receiving_batch_id")!=null,"Use the receiving batch item endpoint to update a sourced receipt");var unit=check(p.shopId(),r);
  db.update("update factory_raw_receivings set material_id=?,unit=?,supplier=?,expected_quantity=?,actual_quantity=?,purchase_cost_per_unit=?,currency=?,batch=?,warehouse_id=?,location_id=?,received_date=?,expiry_date=?,variance_reason=?,note=?,version=version+1,updated_at=now(),updated_by=? where shop_id=? and id=?",
   r.materialId(),unit.name(),r.supplier().trim(),r.expectedQuantity(),r.actualQuantity(),r.purchaseCostPerUnit(),r.currency(),r.batch().trim(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.varianceReason(),r.note(),p.accountId(),p.shopId(),id);
  sources.saveStandalone(p.shopId(),p.accountId(),id,r);return receipt(p.shopId(),id);
 }
 public JsonNode confirm(Authentication auth,long id,String key,Version r) {
  var p=owner(auth);valid(r);return retry(p.shopId(),"confirm:"+id,key,r,()->{
   var old=draft(p.shopId(),id,r.version());var material=row("factory_raw_materials",p.shopId(),((Number)old.get("material_id")).longValue(),true);
   sources.confirm(p.shopId(),old);
   conflict(!Boolean.TRUE.equals(material.get("active")),"Active raw material required");
   location(p.shopId(),((Number)old.get("warehouse_id")).longValue(),((Number)old.get("location_id")).longValue());
   long lot=db.queryForObject("insert into factory_raw_lots(shop_id,receiving_id,material_id,warehouse_id,location_id) select shop_id,id,material_id,warehouse_id,location_id from factory_raw_receivings where shop_id=? and id=? returning id",Long.class,p.shopId(),id);
   db.update("insert into factory_raw_balances(shop_id,lot_id,quantity) values(?,?,?)",p.shopId(),lot,old.get("actual_quantity"));
   db.update("insert into factory_raw_movements(shop_id,lot_id,receiving_id,quantity,created_by) values(?,?,?,?,?)",p.shopId(),lot,id,old.get("actual_quantity"),p.accountId());
   db.update("update factory_raw_receivings set status='CONFIRMED',version=version+1,confirmed_at=now(),confirmed_by=?,updated_at=now(),updated_by=? where shop_id=? and id=?",p.accountId(),p.accountId(),p.shopId(),id);
   return receipt(p.shopId(),id);
  });
 }
 public JsonNode cancel(Authentication auth,long id,Version r) {
  var p=owner(auth);valid(r);lock(p.shopId());draft(p.shopId(),id,r.version());
  db.update("update factory_raw_receivings set status='CANCELLED',version=version+1,updated_at=now(),updated_by=? where shop_id=? and id=?",p.accountId(),p.shopId(),id);return receipt(p.shopId(),id);
 }
 public Page<Map<String,Object>> list(Authentication auth,String kind,int page,int size,Long materialId,Long warehouseId,Long locationId,Status status,LocalDate from,LocalDate to,String batch) {
  long shop=owner(auth).shopId();if(page<0 || size<1 || size>100) throw new IllegalArgumentException("Page must be >=0 and size 1..100");
  if(from!=null && to!=null && from.isAfter(to)) throw new IllegalArgumentException("Invalid date range");
  String select;String source;String order;
  switch(kind) {
   case "materials" -> {select="r.*";source="factory_raw_materials r";order="r.id desc";}
   case "receivings" -> {select="r.*,r.actual_quantity-r.expected_quantity as difference";source="factory_raw_receivings r";order="r.received_date desc,r.id desc";}
   case "stock" -> {select="r.material_id,m.name as material_name,r.unit,l.id as lot_id,r.batch,r.warehouse_id,r.location_id,r.expiry_date,b.quantity,r.purchase_cost_per_unit,r.currency";source="factory_raw_balances b join factory_raw_lots l on l.shop_id=b.shop_id and l.id=b.lot_id join factory_raw_receivings r on r.shop_id=l.shop_id and r.id=l.receiving_id join factory_raw_materials m on m.shop_id=r.shop_id and m.id=r.material_id";order="l.id desc";}
   case "movements" -> {select="v.*,r.material_id,r.unit,r.batch,r.warehouse_id,r.location_id";source="factory_raw_movements v join factory_raw_receivings r on r.shop_id=v.shop_id and r.id=v.receiving_id";order="v.id desc";}
   default -> throw new IllegalArgumentException("Invalid history type");
  }
  String where=" where r.shop_id=?";List<Object> args=new ArrayList<>();args.add(shop);
  if(!kind.equals("materials")) {
   if(materialId!=null){where+=" and r.material_id=?";args.add(materialId);}if(warehouseId!=null){where+=" and r.warehouse_id=?";args.add(warehouseId);}if(locationId!=null){where+=" and r.location_id=?";args.add(locationId);}
   if(status!=null){where+=" and r.status=?";args.add(status.name());}if(from!=null){where+=" and r.received_date>=?";args.add(from);}if(to!=null){where+=" and r.received_date<=?";args.add(to);}if(batch!=null){where+=" and upper(r.batch)=upper(?)";args.add(batch.trim());}
  }
  long total=db.queryForObject("select count(*) from "+source+where,Long.class,args.toArray());args.add(size);args.add((long)page*size);
  var rows=db.queryForList("select "+select+" from "+source+where+" order by "+order+" limit ? offset ?",args.toArray());
  if(kind.equals("receivings"))for(var result:rows)result.put("costingReference",sources.referenceResponse(shop,((Number)result.get("id")).longValue()));
  return new PageImpl<>(rows,PageRequest.of(page,size),total);
 }
}
