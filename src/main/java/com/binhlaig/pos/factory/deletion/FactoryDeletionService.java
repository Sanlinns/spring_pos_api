package com.binhlaig.pos.factory.deletion;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.util.*;

@Service @RequiredArgsConstructor @Transactional
public class FactoryDeletionService {
 private final JdbcTemplate db;
 private final ObjectMapper json;
 private final UserRepository users;
 private final ShopRepository shops;
 private final com.binhlaig.pos.factory.costing.PhotoStorage photos;
 public record DeleteRequest(@NotNull @PositiveOrZero Long version, @NotNull UUID requestId,
                             @Size(max=1000) String reason, JsonNode key) {}
 public record ArchiveRequest(@NotNull @PositiveOrZero Long version, @NotNull JsonNode key,
                              @NotBlank @Size(max=1000) String reason) {}
 private static final Set<String> MODULES=Set.of("warehouses","locations","receivings","costings","costing-items","productions","packing-products");
 public static class Failure extends ResponseStatusException {
  public final String code;
  public Failure(HttpStatus status,String code,String message){super(status,message);this.code=code;}
  @Override public String getMessage(){return code+": "+getReason();}
 }
 AccountPrincipal owner(Authentication authentication){
  var p=AccountPrincipal.require(authentication);
  if(p.requireUser(users).getRole()!=Role.ADMIN || authentication.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
      || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->new Failure(HttpStatus.FORBIDDEN,"FORBIDDEN","Factory shop required")).getBusinessType()))
   throw new Failure(HttpStatus.FORBIDDEN,"FORBIDDEN","Factory ADMIN required");
  return p;
 }
 private void identity(String module,long id){if(!MODULES.contains(module)||id<=0)throw new IllegalArgumentException("Valid Factory module and positive record ID required");}
 private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("Invalid deletion request");}}
 private JsonNode query(String sql,Object... args){
  try{return json.readTree(db.queryForObject(sql,String.class,args));}
  catch(DataAccessException failure){throw translate(failure);}
  catch(java.io.IOException failure){throw new IllegalStateException("Invalid database response",failure);}
 }
 private RuntimeException translate(DataAccessException failure){
  if(failure.getMostSpecificCause() instanceof SQLException sql){
   String message=Objects.toString(sql.getMessage(),"");String state=Objects.toString(sql.getSQLState(),"");
   if(state.equals("P0002"))return new Failure(HttpStatus.NOT_FOUND,"RECORD_NOT_FOUND","Factory record not found");
   if(state.equals("42501"))return new Failure(HttpStatus.FORBIDDEN,"FORBIDDEN","Factory deletion permission required");
   if(state.startsWith("22"))return new Failure(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Invalid identity, version or request fields");
   for(String code:List.of("PACKING_PRODUCT_DISPATCHED","PACKING_PRODUCT_SOLD","PACKING_PRODUCT_REFERENCED","PACKING_PRODUCT_STOCK_CONFLICT","PACKING_PRODUCT_IMMUTABLE_DEPENDENCY","PACKING_PRODUCT_NOT_FOUND","COSTING_REFERENCED","WAREHOUSE_REFERENCED","PRODUCTION_REFERENCED","RECEIVING_REFERENCED","RECEIVING_SHARED_STOCK","STOCK_CONFLICT","STALE_VERSION","IDEMPOTENCY_CONFLICT"))
    if(message.contains(code))return new Failure(HttpStatus.CONFLICT,code, switch(code){
     case "STALE_VERSION" -> "Reload the record and repeat the preview";
     case "IDEMPOTENCY_CONFLICT" -> "Request ID was used with a different actor or payload";
     default -> "Retained history or inconsistent inventory prevents deletion; use archive where available";
    });
   if(Set.of("23503","23514").contains(state))return new Failure(HttpStatus.CONFLICT,"IMMUTABLE_DEPENDENCY","Dependent records must be retained");
   if(Set.of("40P01","40001","55P03").contains(state))return new Failure(HttpStatus.CONFLICT,"STOCK_CONFLICT","Concurrent inventory change; reload and retry");
  }
  return failure;
 }
 private ObjectNode key(long id,JsonNode input,boolean deleting){
  if(input==null||!input.isObject())throw new IllegalArgumentException("Complete Packing Product key required");
  // Accept only the business identity; do not persist arbitrary client fields.
  ObjectNode result=json.createObjectNode();result.put("costingItemId",id);
  for(String field:List.of("costingSheetId","sourceVersion","warehouseId","locationId")){
   long value;
   try{value=Long.parseLong(input.path(field).asText());}catch(NumberFormatException e){throw new IllegalArgumentException("Invalid "+field);}
   if(value<(field.equals("sourceVersion")?0:1))throw new IllegalArgumentException("Invalid "+field);result.put(field,value);
  }
  String batch=input.path("batch").asText();if(!input.path("batch").isTextual()||batch.isBlank()||batch.length()>100)throw new IllegalArgumentException("Batch requires 1..100 characters");
  result.put("batch",batch.strip().toUpperCase(Locale.ROOT));
  if(deleting){
   JsonNode productions=input.path("productions");if(!productions.isArray()||productions.isEmpty()||productions.size()>1000)throw new IllegalArgumentException("Complete Production IDs and versions required");
   var accepted=result.putArray("productions");
   for(JsonNode p:productions){
    for(String field:List.of("id","version"))if(!p.path(field).isIntegralNumber()||!p.path(field).canConvertToLong()||p.path(field).asLong()<(field.equals("id")?1:0))throw new IllegalArgumentException("Invalid Production "+field);
    accepted.addObject().put("id",p.path("id").asLong()).put("version",p.path("version").asLong());
   }
  }
  return result;
 }
 public JsonNode preview(Authentication authentication,String module,long id,Map<String,String> fields){
  var p=owner(authentication);identity(module,id);
  JsonNode request=module.equals("packing-products")?key(id,json.valueToTree(fields),false):json.createObjectNode();
  ObjectNode result=(ObjectNode)query("select factory_preview_delete(?,?,?,?,?::jsonb)::text",p.shopId(),p.accountId(),module,id,encode(request));
  if(module.equals("packing-products")){
   JsonNode state=query("select jsonb_build_object('archiveVersion',coalesce(max(version),0),'archived',coalesce(bool_or(archived),false))::text from factory_packing_product_archives where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=?",
     p.shopId(),id,request.path("sourceVersion").asLong(),request.path("warehouseId").asLong(),request.path("locationId").asLong(),request.path("batch").asText());
   result.setAll((ObjectNode)state);
  }
  return result;
 }
 public JsonNode delete(Authentication authentication,String module,long id,DeleteRequest request){
  var p=owner(authentication);identity(module,id);
  if(request==null||request.version()==null||request.version()<0||request.requestId()==null||request.reason()!=null&&request.reason().length()>1000)throw new IllegalArgumentException("Version and requestId required; reason maximum 1000 characters");
  JsonNode identity=module.equals("packing-products")?key(id,request.key(),true):json.createObjectNode();
  ObjectNode result=(ObjectNode)query("select factory_execute_delete(?,?,?,?,?,?::jsonb,?,?)::text",p.shopId(),p.accountId(),module,id,request.version(),encode(identity),request.reason(),request.requestId());
  JsonNode keys=result.remove("cleanupPhotoKeys");
  if(keys!=null&&!keys.isEmpty())org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
   @Override public void afterCommit(){keys.forEach(k->{try{photos.delete(k.asText());}catch(java.io.IOException e){org.slf4j.LoggerFactory.getLogger(FactoryDeletionService.class).error("Deleted Costing photo cleanup failed",e);}});}
  });
  return result;
 }
 public JsonNode archive(Authentication authentication,long id,ArchiveRequest request,boolean archive){
  var p=owner(authentication);if(id<=0||request==null||request.version()==null||request.version()<0||request.reason()==null||request.reason().isBlank()||request.reason().length()>1000)throw new IllegalArgumentException("Archive version, key and reason required");
  return query("select factory_archive_packing_product(?,?,?::jsonb,?,?,?)::text",p.shopId(),p.accountId(),encode(key(id,request.key(),true)),request.version(),archive,request.reason());
 }
 public Object archives(Authentication authentication){
  long shop=owner(authentication).shopId();
  return db.queryForList("select a.*,p.sheet_id,p.barcode,p.snapshot->>'productName' as product_name from factory_packing_product_archives a join factory_packing_stock_all p using(shop_id,item_id,source_version,warehouse_id,location_id,batch) where a.shop_id=? and a.archived order by a.updated_at desc,a.item_id",shop);
 }
}
