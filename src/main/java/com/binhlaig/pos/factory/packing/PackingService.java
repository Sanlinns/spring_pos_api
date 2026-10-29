package com.binhlaig.pos.factory.packing;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import com.binhlaig.pos.admin.ShopRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;

@Service @RequiredArgsConstructor @Transactional
public class PackingService {
 private final JdbcTemplate db;
 private final ObjectMapper json;
 private final UserRepository users;
 private final ShopRepository shops;

 @Transactional
 public JsonNode deletePackingProduct(Authentication authentication,DeletePackingProductRequest request){
  var principal=owner(authentication);
  var violations=jakarta.validation.Validation.buildDefaultValidatorFactory();
  try(var factory=violations){
   if(request==null || !factory.getValidator().validate(request).isEmpty())throw new IllegalArgumentException("Complete product identity and Production versions required");
  }
  try {
   return tree(db.queryForObject("select factory_delete_packing_product(?,?,?,?,?,?,?,?::jsonb,?)::text",String.class,
    principal.shopId(),principal.accountId(),request.costingSheetId(),request.costingItemId(),request.sourceVersion(),request.warehouseId(),request.locationId(),
    encode(Map.of("batch",request.batch().strip().toUpperCase(Locale.ROOT),"productions",request.productions())),request.reason()));
  } catch(org.springframework.dao.DataAccessException failure){
   Throwable cause=failure.getMostSpecificCause();
   if(cause instanceof java.sql.SQLException sql){
    String code=Objects.toString(sql.getMessage(),"");
    for(String expected:List.of("PACKING_PRODUCT_REFERENCED","PACKING_PRODUCT_DISPATCHED","PACKING_PRODUCT_SOLD","PACKING_PRODUCT_STOCK_CONFLICT","PACKING_PRODUCT_IMMUTABLE_DEPENDENCY","STALE_VERSION"))
     if(code.contains(expected))throw new Conflict(expected,Map.of("message",switch(expected){
      case "STALE_VERSION" -> "Reload product and Production versions";
      case "PACKING_PRODUCT_REFERENCED" -> "Order or reservation history must be retained";
      case "PACKING_PRODUCT_DISPATCHED" -> "Dispatch history must be retained";
      case "PACKING_PRODUCT_SOLD" -> "POS sale history must be retained";
      case "PACKING_PRODUCT_STOCK_CONFLICT" -> "Finished or Bulk inventory does not reconcile with its recorded movements";
      default -> "Retained mapping, receiving, archive, other Production, or irreversible waste prevents deletion";
     }));
    if(code.contains("PACKING_PRODUCT_NOT_FOUND"))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Packing Product not found");
    if("42501".equals(sql.getSQLState()))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory deletion authorization required");
    if("23503".equals(sql.getSQLState()))throw new Conflict("PACKING_PRODUCT_IMMUTABLE_DEPENDENCY",Map.of("message","Dependent history must be retained"));
    if(Set.of("40P01","40001","55P03").contains(sql.getSQLState()))throw new Conflict("PACKING_PRODUCT_STOCK_CONFLICT",Map.of("message","Concurrent stock change; reload and retry"));
   }
   throw failure;
  }
 }

 public static class Conflict extends RuntimeException {
  public final String code; public final Object details;
  Conflict(String code,Object details){super(code);this.code=code;this.details=details;}
 }
 static void conflict(boolean condition,String code,Object details){if(condition)throw new Conflict(code,details);}
 AccountPrincipal owner(Authentication a){
  var p=AccountPrincipal.require(a);
  if(p.requireUser(users).getRole()!=Role.ADMIN || a.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("ROLE_ADMIN"))
   || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->new ResponseStatusException(HttpStatus.FORBIDDEN)).getBusinessType()))
   throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory owner required");
  return p;
 }
 void lock(long shop){db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop);}
 String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalArgumentException("Invalid JSON",e);}}
 JsonNode tree(String s){try{return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).with(DeserializationFeature.USE_LONG_FOR_INTS).readTree(s);}catch(Exception e){throw new IllegalStateException(e);}}
 static String text(String s,int max,boolean required){
  if(required&&(s==null||s.isBlank()) || s!=null&&s.length()>max)throw new IllegalArgumentException("Invalid text, maximum "+max);
  return s==null?null:s.strip();
 }
 static UUID uuid(JsonNode n,String field){try{return UUID.fromString(n.path(field).asText());}catch(Exception e){throw new IllegalArgumentException("Invalid "+field);}}
 static long number(JsonNode n,String field){if(!n.hasNonNull(field)||!n.path(field).canConvertToLong()||!n.path(field).isIntegralNumber()||n.path(field).asLong()<0)throw new IllegalArgumentException("Invalid "+field);return n.path(field).asLong();}
 static BigDecimal decimal(JsonNode n,String field){try{var v=new BigDecimal(n.path(field).asText());if(v.precision()>60||Math.abs(v.scale())>64)throw new IllegalArgumentException();return v;}catch(Exception e){throw new IllegalArgumentException("Invalid "+field);}}
 static void page(int p,int s){if(p<0||s<1||s>100)throw new IllegalArgumentException("Invalid pagination");}
 public record Customer(String type,String code,String name,String phone,String address,Boolean active,Long version){}
 static String code(String code){
  var c=code==null||code.isBlank()?"CU-"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT):code.strip().toUpperCase(Locale.ROOT);
  if(!c.matches("[A-Z0-9][A-Z0-9._:-]{0,99}")||c.startsWith("FC-"))throw new IllegalArgumentException("Invalid customer code; FC- is reserved for products");return c;
 }
 public JsonNode saveCustomer(Authentication a,UUID id,Customer c){
  long shop=owner(a).shopId();lock(shop);
  if(c==null||!Set.of("SHOP","CUSTOMER").contains(Objects.toString(c.type(),"")))throw new IllegalArgumentException("Invalid destination type");
  var name=text(c.name(),200,true);var phone=text(c.phone(),50,false);var address=text(c.address(),2000,false);
  String barcode=code(c.code());
  if(id==null){id=UUID.randomUUID();db.update("insert into factory_customers(id,shop_id,type,code,name,phone,address,active) values(?,?,?,?,?,?,?,?)",id,shop,c.type(),barcode,name,phone,address,c.active()==null||c.active());}
  else {
   customer(shop,id,false);
   if(c.version()==null||c.version()<0)throw new IllegalArgumentException("Version required");
   conflict(db.update("update factory_customers set type=?,code=?,name=?,phone=?,address=?,active=?,version=version+1 where shop_id=? and id=? and version=?",c.type(),barcode,name,phone,address,c.active()==null||c.active(),shop,id,c.version())!=1,"STALE_VERSION",Map.of("customerId",id));
  }
  return customer(shop,id,false);
 }
 JsonNode customer(long shop,UUID id,boolean active){
  var rows=db.queryForList("select jsonb_build_object('id',id,'type',type,'code',code,'name',name,'phone',phone,'address',address,'active',active,'version',version)::text as value from factory_customers where shop_id=? and id=?"+(active?" and active":""),shop,id);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Customer not found or inactive");return tree((String)rows.getFirst().get("value"));
 }
 public JsonNode getCustomer(Authentication a,UUID id){return customer(owner(a).shopId(),id,false);}
 public Object customers(Authentication a,String search,Boolean active,int page,int size){
  long shop=owner(a).shopId();page(page,size);text(search,200,false);
  var args=new ArrayList<Object>(List.of(shop,search,search,search));
  String where=" where shop_id=? and (strpos(lower(name),lower(?))>0 or strpos(lower(code),lower(?))>0 or strpos(coalesce(phone,''),?)>0)";
  if(active!=null){where+=" and active=?";args.add(active);}
  long total=db.queryForObject("select count(*) from factory_customers"+where,Long.class,args.toArray());args.add(size);args.add((long)page*size);
  var ids=db.query("select id from factory_customers"+where+" order by name,id limit ? offset ?",(r,n)->r.getObject(1,UUID.class),args.toArray());
  return Map.of("content",ids.stream().map(id->customer(shop,id,false)).toList(),"totalElements",total,"page",page,"size",size);
 }
 ObjectNode product(Map<String,Object> r){
  ObjectNode n=json.createObjectNode();
  for(var pair:List.of(new String[]{"sheet_id","costingSheetId"},new String[]{"item_id","costingItemId"},new String[]{"source_version","sourceVersion"},new String[]{"warehouse_id","warehouseId"},new String[]{"location_id","locationId"},new String[]{"pricing_version","pricingVersion"}))n.set(pair[1],json.valueToTree(r.get(pair[0])));
  for(String key:List.of("batch","currency","barcode"))n.put(key,Objects.toString(r.get(key),""));
  n.put("saleUnit",(String)r.get("sale_unit"));
  var snapshot=tree(r.get("snapshot").toString());
  for(String key:List.of("productName","packageSize","packageSizeUnit","packagedPhotoUrl"))n.set(key,snapshot.path(key));
  n.put("stockReference",r.get("item_id")+":"+r.get("source_version")+":"+r.get("warehouse_id")+":"+r.get("location_id")+":"+r.get("batch"));
  var productions=tree(r.get("productions").toString());n.set("productions",productions);var ids=n.putArray("productionIds");productions.forEach(p->ids.add(p.path("id").asLong()));
  BigDecimal price=(BigDecimal)r.get("current_price");
  n.put("unitPrice",price==null?null:price.toPlainString());
  n.put("orderable",Boolean.TRUE.equals(r.get("location_active"))&&price!=null&&price.signum()>0);
  var onHand=(BigDecimal)r.get("quantity");var reserved=(BigDecimal)r.get("reserved_quantity");
  n.put("onHandQuantity",onHand.toPlainString());n.put("reservedQuantity",reserved.toPlainString());n.put("availableQuantity",onHand.subtract(reserved).toPlainString());
  return n;
 }
 public Object products(Authentication a,String search,String barcode,Long warehouse,Long location,String batch,int page,int size){
  return products(owner(a).shopId(),search,barcode,warehouse,location,batch,page,size);
 }
 Object products(long shop,String search,String barcode,Long warehouse,Long location,String batch,int page,int size){
  page(page,size);text(search,200,false);text(barcode,100,false);text(batch,100,false);
  String where=" where shop_id=? and (strpos(lower(snapshot->>'productName'),lower(?))>0 or strpos(lower(barcode),lower(?))>0)";
  var args=new ArrayList<Object>(List.of(shop,search,search));
  if(barcode!=null){where+=" and barcode=?";args.add(barcode.strip().toUpperCase(Locale.ROOT));}
  if(warehouse!=null){where+=" and warehouse_id=?";args.add(warehouse);}if(location!=null){where+=" and location_id=?";args.add(location);}
  if(batch!=null){where+=" and batch=upper(trim(?))";args.add(batch);}
  long total=db.queryForObject("select count(*) from factory_packing_stock"+where,Long.class,args.toArray());args.add(size);args.add((long)page*size);
  return Map.of("content",db.queryForList("select * from factory_packing_stock"+where+" order by item_id,source_version,warehouse_id,location_id,batch limit ? offset ?",args.toArray()).stream().map(this::product).toList(),"page",page,"size",size,"totalElements",total);
 }
 public Object lookup(Authentication a,String barcode){
  long shop=owner(a).shopId();String c=text(barcode,100,true).toUpperCase(Locale.ROOT);
  var results=new ArrayList<Object>();
  db.query("select id from factory_customers where shop_id=? and code=? and active",(r,n)->r.getObject(1,UUID.class),shop,c).forEach(id->results.add(Map.of("type","CUSTOMER","customer",customer(shop,id,true))));
  var products=products(shop,"",c,null,null,null,0,100);
  if(((Number)((Map<?,?>)products).get("totalElements")).longValue()>0)results.add(Map.of("type","PRODUCT","products",products));
  return Map.of("barcode",c,"results",results);
 }
 JsonNode retry(long shop,String operation,String key,Object payload,Supplier<JsonNode> action){
  if(key==null||!key.matches("[A-Za-z0-9._:-]{8,128}"))throw new IllegalArgumentException("Idempotency-Key requires 8..128 ASCII letters, digits, . _ : -");
  lock(shop);String body=encode(payload);
  var previous=db.queryForList("select payload::text,response::text from factory_order_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
  if(!previous.isEmpty()){var r=previous.getFirst();conflict(!tree(body).equals(tree((String)r.get("payload"))),"IDEMPOTENCY_CONFLICT",Map.of("operation",operation));var cached=tree((String)r.get("response")); if(cached.hasNonNull("id")) order(shop,uuid(cached,"id")); return cached;}
  var result=action.get();db.update("insert into factory_order_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,body,encode(result));return result;
 }
 ObjectNode order(long shop,UUID id){
  var rows=db.queryForList("select *,document::text as body from factory_orders where shop_id=? and id=? and deleted_at is null",shop,id);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found");var r=rows.getFirst();var n=(ObjectNode)tree((String)r.get("body"));
  n.put("id",id.toString());n.put("orderNumber",(String)r.get("order_number"));n.put("status",(String)r.get("status"));n.put("version",((Number)r.get("version")).longValue());n.set("clientDraftId",json.valueToTree(r.get("client_draft_id")));return n;
 }
 public JsonNode getOrder(Authentication a,UUID id){return order(owner(a).shopId(),id);}
 public Object orders(Authentication a,String status,int page,int size){
  long shop=owner(a).shopId();page(page,size);if(status!=null&&!Set.of("DRAFT","CONFIRMED","CANCELLED").contains(status))throw new IllegalArgumentException("Invalid status");
  String where=" where shop_id=? and deleted_at is null"+(status==null?"":" and status=?");var args=new ArrayList<Object>();args.add(shop);if(status!=null)args.add(status);
  long total=db.queryForObject("select count(*) from factory_orders"+where,Long.class,args.toArray());args.add(size);args.add((long)page*size);
  var ids=db.query("select id from factory_orders"+where+" order by created_at desc,id limit ? offset ?",(r,n)->r.getObject(1,UUID.class),args.toArray());return Map.of("content",ids.stream().map(id->order(shop,id)).toList(),"totalElements",total,"page",page,"size",size);
 }
 static void version(JsonNode old,JsonNode request){conflict(number(old,"version")!=number(request,"version"),"STALE_VERSION",Map.of("currentVersion",old.path("version")));}
 static void draft(JsonNode old){conflict(!old.path("status").asText().equals("DRAFT"),"INVALID_STATUS",Map.of("status",old.path("status")));}
 static String stockKey(JsonNode l){return number(l,"costingItemId")+":"+number(l,"sourceVersion")+":"+number(l,"warehouseId")+":"+number(l,"locationId")+":"+text(l.path("batch").asText(),100,true).toUpperCase(Locale.ROOT);}
 ObjectNode resolve(long shop,JsonNode l){return resolve(shop,l,true);}
 ObjectNode resolve(long shop,JsonNode l,boolean allowArchived){
  db.queryForList("select id from factory_costing_sheets where shop_id=? and id=? for share",shop,number(l,"costingSheetId"));
  db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.shop_id=l.shop_id and w.id=l.warehouse_id where l.shop_id=? and l.warehouse_id=? and l.id=? for share of l,w",shop,number(l,"warehouseId"),number(l,"locationId"));
  var rows=db.queryForList("select * from "+(allowArchived?"factory_packing_stock_all":"factory_packing_stock")+" where shop_id=? and sheet_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=upper(trim(?))",shop,number(l,"costingSheetId"),number(l,"costingItemId"),number(l,"sourceVersion"),number(l,"warehouseId"),number(l,"locationId"),text(l.path("batch").asText(),100,true));
  conflict(rows.isEmpty(),"STOCK_UNAVAILABLE",Map.of("stockReference",stockKey(l)));
  var p=product(rows.getFirst());conflict(!p.path("orderable").asBoolean(),"PRICE_UNAVAILABLE",p);return p;
 }
 static void quote(JsonNode line,JsonNode current){
  conflict(!line.hasNonNull("pricingVersion")||number(line,"pricingVersion")!=number(current,"pricingVersion")||decimal(line,"unitPrice").compareTo(decimal(current,"unitPrice"))!=0||!line.path("currency").asText().equals(current.path("currency").asText()),"PRICE_CHANGED",Map.of("current",current));
 }
 ObjectNode document(long shop,JsonNode request,JsonNode old){
  UUID buyer=uuid(request,"buyerId");var customer=customer(shop,buyer,true);
  var result=json.createObjectNode();result.put("buyerId",buyer.toString());result.set("customer",customer);
  try{var date=LocalDate.parse(request.path("deliveryDate").asText());if(date.getYear()<1900||date.getYear()>9999)throw new IllegalArgumentException();result.put("deliveryDate",date.toString());}catch(Exception e){throw new IllegalArgumentException("Invalid deliveryDate");}
  for(var field:List.of(new String[]{"phone","50"},new String[]{"address","2000"},new String[]{"note","2000"}))result.put(field[0],text(request.path(field[0]).isNull()?null:request.path(field[0]).asText(),Integer.parseInt(field[1]),false));
  var lines=request.path("lines");if(!lines.isArray()||lines.isEmpty()||lines.size()>100)throw new IllegalArgumentException("Require 1..100 lines");
  var accepted=new HashMap<String,JsonNode>();if(old!=null)old.path("lines").forEach(l->accepted.put(stockKey(l),l));
  var seen=new HashSet<String>();var output=result.putArray("lines");BigDecimal total=BigDecimal.ZERO;String currency=null;
  for(var l:lines){
   String key=stockKey(l);if(!seen.add(key))throw new IllegalArgumentException("Duplicate stock key");
   var qty=decimal(l,"quantity");if(qty.signum()<=0||qty.stripTrailingZeros().scale()>0||qty.compareTo(BigDecimal.TEN.pow(24))>=0)throw new IllegalArgumentException("Quantity requires positive whole packages below 1e24");
   ObjectNode current=resolve(shop,l,accepted.containsKey(key));ObjectNode line;
   if(accepted.containsKey(key)){var frozen=accepted.get(key);conflict(number(l,"costingSheetId")!=number(frozen,"costingSheetId"),"INVALID_STOCK_REFERENCE",Map.of());line=((ObjectNode)frozen).deepCopy();}
   else {quote(l,current);line=current.deepCopy();for(String field:List.of("onHandQuantity","reservedQuantity","availableQuantity","orderable"))line.remove(field);}
   String money=line.path("currency").asText();if(!Set.of("MMK","JPY").contains(money))throw new IllegalArgumentException("Unsupported currency");
   if(currency!=null&&!currency.equals(money))throw new IllegalArgumentException("Mixed currencies are unsupported");currency=money;
   var amount=qty.multiply(decimal(line,"unitPrice"));total=total.add(amount);line.put("quantity",qty.toBigIntegerExact().toString());line.put("lineTotal",amount.toPlainString());output.add(line);
  }
  result.put("currency",currency);result.put("total",total.toPlainString());return result;
 }
 public JsonNode create(Authentication a,String key,JsonNode request){
  var p=owner(a);return retry(p.shopId(),"CREATE",key,request,()->{
   UUID client=request.hasNonNull("clientDraftId")?uuid(request,"clientDraftId"):null;
   if(client!=null){var existing=db.queryForList("select id,import_payload::text as payload from factory_orders where shop_id=? and client_draft_id=?",p.shopId(),client);if(!existing.isEmpty()){var r=existing.getFirst();conflict(!tree((String)r.get("payload")).equals(tree(encode(request))),"CLIENT_DRAFT_CONFLICT",Map.of("orderId",r.get("id")));return order(p.shopId(),(UUID)r.get("id"));}}
   var doc=document(p.shopId(),request,null);UUID id=UUID.randomUUID();db.update("insert into factory_orders(id,shop_id,buyer_id,client_draft_id,import_payload,document,created_by) values(?,?,?,?,?::jsonb,?::jsonb,?)",id,p.shopId(),uuid(request,"buyerId"),client,encode(request),encode(doc),p.accountId());return order(p.shopId(),id);
  });
 }
 public JsonNode delete(Authentication a,UUID id,JsonNode request){
  var p=owner(a);long shop=p.shopId();lock(shop);
  var rows=db.queryForList("select status,version,deleted_at from factory_orders where shop_id=? and id=? for update",shop,id);
  if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found");
  var row=rows.getFirst();long requested=number(request,"version"), current=((Number)row.get("version")).longValue();
  // Exact retry of the successful deletion is safe even after a lost response.
  if(row.get("deleted_at")!=null){conflict(requested!=current-1,"STALE_VERSION",Map.of("currentVersion",current));return json.createObjectNode().put("id",id.toString()).put("deleted",true).put("version",current);}
  conflict(requested!=current,"STALE_VERSION",Map.of("currentVersion",current));
  conflict(!"DRAFT".equals(row.get("status")),"INVALID_STATUS",Map.of("message","Only DRAFT orders can be deleted. Use the existing cancellation workflow for CONFIRMED orders; CANCELLED history is retained."));
  conflict(Boolean.TRUE.equals(db.queryForObject("select factory_order_has_references(?,?)",Boolean.class,shop,id)),"ORDER_REFERENCED",Map.of("message","Order has reservation, dispatch or fulfillment history and must be retained"));
  conflict(db.update("update factory_orders set deleted_at=now(),deleted_by=?,version=version+1,updated_at=now() where shop_id=? and id=? and version=? and deleted_at is null",p.accountId(),shop,id,requested)!=1,"STALE_VERSION",Map.of("currentVersion",current));
  return json.createObjectNode().put("id",id.toString()).put("deleted",true).put("version",current+1);
 }
 public JsonNode update(Authentication a,UUID id,JsonNode request){
  long shop=owner(a).shopId();lock(shop);var old=order(shop,id);version(old,request);draft(old);var doc=document(shop,request,old);
  db.update("update factory_orders set buyer_id=?,document=?::jsonb,version=version+1,updated_at=now() where shop_id=? and id=?",uuid(request,"buyerId"),encode(doc),shop,id);return order(shop,id);
 }
 public JsonNode transition(Authentication a,UUID id,String operation,String key,JsonNode request){
  long shop=owner(a).shopId();return retry(shop,operation+":"+id,key,request,()->{
   db.queryForList("select id from factory_orders where shop_id=? and id=? for update",shop,id);
   var old=order(shop,id);version(old,request);
   if(operation.equals("reprice")){
    draft(old);var quotes=request.path("lines");if(!quotes.isArray()||quotes.size()!=old.path("lines").size())throw new IllegalArgumentException("Reprice requires all quoted lines");
    var doc=old.deepCopy();BigDecimal total=BigDecimal.ZERO;
    for(int i=0;i<quotes.size();i++){var line=(ObjectNode)doc.path("lines").get(i);var q=quotes.get(i);if(!stockKey(line).equals(stockKey(q)))throw new IllegalArgumentException("Reprice lines must retain order and stock identity");var current=resolve(shop,line);quote(q,current);line.set("unitPrice",current.path("unitPrice"));line.set("pricingVersion",current.path("pricingVersion"));var amount=decimal(line,"quantity").multiply(decimal(line,"unitPrice"));line.put("lineTotal",amount.toPlainString());total=total.add(amount);}
    doc.put("total",total.toPlainString());doc.remove(List.of("id","status","version","orderNumber","clientDraftId"));db.update("update factory_orders set document=?::jsonb,version=version+1,updated_at=now() where shop_id=? and id=?",encode(doc),shop,id);return order(shop,id);
   }
   if(operation.equals("confirm")){
    draft(old);customer(shop,uuid(old,"buyerId"),true);
    // Same lock order as checkout: shop advisory lock, then sorted finished keys.
    var lines=new ArrayList<JsonNode>();old.path("lines").forEach(lines::add);
    lines.sort(Comparator.comparingLong((JsonNode l)->number(l,"costingItemId")).thenComparingLong(l->number(l,"sourceVersion")).thenComparingLong(l->number(l,"warehouseId")).thenComparingLong(l->number(l,"locationId")).thenComparing(l->l.path("batch").asText()));
    for(var l:lines){
     db.queryForList("select item_id from factory_finished_balances where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=? for update",shop,number(l,"costingItemId"),number(l,"sourceVersion"),number(l,"warehouseId"),number(l,"locationId"),l.path("batch").asText());
     var current=resolve(shop,l);quote(l,current);
     conflict(decimal(current,"availableQuantity").compareTo(decimal(l,"quantity"))<0,"STOCK_SHORTAGE",Map.of("stockReference",stockKey(l),"requestedQuantity",l.path("quantity").asText(),"availableQuantity",current.path("availableQuantity").asText()));
     db.update("insert into factory_order_reservations(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity) values(?,?,?,?,?,?,?,?)",shop,id,number(l,"costingItemId"),number(l,"sourceVersion"),number(l,"warehouseId"),number(l,"locationId"),l.path("batch").asText(),decimal(l,"quantity"));
    }
   }else if(operation.equals("cancel")){
    conflict(old.path("status").asText().equals("CANCELLED"),"INVALID_STATUS",Map.of("status","CANCELLED"));
    conflict(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_dispatch_movements where shop_id=? and order_id=?)",Boolean.class,shop,id)),"ORDER_ALREADY_DISPATCHED",Map.of("message","Whole-order cancellation after shipping is unsupported; returns/cancel-remaining require future explicit operations"));
    db.queryForList("select b.item_id from factory_finished_balances b join factory_order_reservations r on r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.batch=b.batch where r.shop_id=? and r.order_id=? and r.released_at is null order by b.item_id,b.source_version,b.warehouse_id,b.location_id,b.batch for update of b",shop,id);
    db.update("update factory_order_reservations set released_at=now() where shop_id=? and order_id=? and released_at is null",shop,id);
   }else throw new IllegalArgumentException("Unsupported operation");
   db.update("update factory_orders set status=?,version=version+1,updated_at=now() where shop_id=? and id=?",operation.equals("confirm")?"CONFIRMED":"CANCELLED",shop,id);return order(shop,id);
  });
 }
}
