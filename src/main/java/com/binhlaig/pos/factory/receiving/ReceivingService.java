//package com.binhlaig.pos.factory.receiving;
//
//import com.binhlaig.pos.admin.*;
//import com.binhlaig.pos.auth.*;
//import com.binhlaig.pos.user.*;
//import com.binhlaig.pos.factory.costing.*;
//import com.fasterxml.jackson.databind.*;
//import com.fasterxml.jackson.databind.node.ObjectNode;
//import lombok.RequiredArgsConstructor;
//import org.springframework.stereotype.Service;
//import org.springframework.transaction.annotation.Transactional;
//import org.springframework.jdbc.core.JdbcTemplate;
//import org.springframework.security.core.Authentication;
//import org.springframework.http.HttpStatus;
//import org.springframework.web.server.ResponseStatusException;
//import org.springframework.data.domain.*;
//import java.math.*;
//import java.time.*;
//import java.util.*;
//import java.util.function.Supplier;
//import static com.binhlaig.pos.factory.receiving.ReceivingDtos.*;
//
///** PostgreSQL ledger operations share the JPA transaction manager's datasource/transaction. */
//@Service @RequiredArgsConstructor @Transactional
//public class ReceivingService {
//    private final JdbcTemplate db;
//    private final ObjectMapper json;
//    private final CostingRepository sheets;
//    private final UserRepository users;
//    private final ShopRepository shops;
//
//    private AccountPrincipal owner(Authentication auth) {
//        var p=AccountPrincipal.require(auth);
//        if(p.requireUser(users).getRole()!=Role.ADMIN || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
//                || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->error(HttpStatus.FORBIDDEN,"Shop unavailable")).getBusinessType()))
//            throw error(HttpStatus.FORBIDDEN,"Factory owner required");
//        return p;
//    }
//    private static ResponseStatusException error(HttpStatus s,String m) { return new ResponseStatusException(s,m); }
//    private static void conflict(boolean condition,String message) { if(condition) throw error(HttpStatus.CONFLICT,message); }
//    private JsonNode tree(String value) {
//        try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value); } catch(Exception e) { throw new IllegalStateException("Invalid stored JSON",e); }
//    }
//    private String encode(Object value) {
//        try { return json.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Invalid request",e); }
//    }
//    // Serialize receiving writes within one shop, including retries with changed batch values.
//    // PostgreSQL transaction locks release on both commit and rollback, across app instances.
//    private void lock(long shop) { db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop); }
//    private JsonNode retry(long shop,String operation,String key,Object payload,Supplier<JsonNode> action) {
//        if(key==null || !key.matches("[A-Za-z0-9._:-]{8,128}")) throw new IllegalArgumentException("Idempotency-Key required: 8..128 ASCII letters, digits, . _ : -");
//        lock(shop);
//        String body=encode(payload);
//        var previous=db.queryForList("select payload::text,response::text from factory_receiving_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
//        if(!previous.isEmpty()) {
//            var row=previous.getFirst();
//            conflict(!tree((String)row.get("payload")).equals(tree(body)),"Idempotency key reused with different payload");
//            return tree((String)row.get("response"));
//        }
//        JsonNode result=action.get();
//        db.update("insert into factory_receiving_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,body,encode(result));
//        return result;
//    }
//    private CostingItem source(long shop,long sheet,long item,Long version) {
//        // Shared sheet lock prevents concurrent source deletion/version mutation until commit.
//        var locked=db.queryForList("select id from factory_costing_sheets where id=? and shop_id=? for share",sheet,shop);
//        if(locked.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Costing source not found");
//        var s=sheets.findByIdAndShopId(sheet,shop).orElseThrow(()->error(HttpStatus.NOT_FOUND,"Costing source not found"));
//        var i=s.getItems().stream().filter(x->x.getId()==item).findFirst().orElseThrow(()->error(HttpStatus.NOT_FOUND,"Costing source not found"));
//        conflict(s.getStatus()!=CostingSheet.Status.FINALIZED,"Finalized costing source required");
//        conflict(version!=null && !version.equals(s.getVersion()),"Costing source changed; reload source");
//        var r=i.getSnapshot();
//        conflict(r==null || !r.ready() || r.values()==null,"Complete costing calculation required");
//        var q=r.values().get("saleUnits"); var c=r.values().get("costPerUnit");
//        conflict(q==null || q.signum()<=0 || q.stripTrailingZeros().scale()>0 || q.precision()>24
//                || c==null || c.signum()<0 || c.compareTo(BigDecimal.TEN.pow(30))>=0 || c.scale()>64 || c.precision()>34,"Invalid finished quantity or cost");
//        return i;
//    }
//    private void location(long shop,long warehouse,long location) {
//        var rows=db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.id=l.warehouse_id and w.shop_id=l.shop_id where l.shop_id=? and l.warehouse_id=? and l.id=? and l.active and w.active for share of l,w",shop,warehouse,location);
//        if(rows.isEmpty()) throw new IllegalArgumentException("Active warehouse and storage location required");
//    }
//    static void validate(Save r,BigDecimal expected) {
//        if(r.actualQuantity()==null || r.actualQuantity().signum()<=0 || r.actualQuantity().stripTrailingZeros().scale()>0 || r.actualQuantity().precision()>24)
//            throw new IllegalArgumentException("Actual quantity must be a positive whole number, max 24 digits");
//        if(r.actualQuantity().compareTo(expected)!=0 && (r.varianceReason()==null || r.varianceReason().isBlank()))
//            throw new IllegalArgumentException("Variance reason required when quantities differ");
//        if(r.receivedDate()==null || r.receivedDate().isBefore(LocalDate.of(1900,1,1)) || r.receivedDate().isAfter(LocalDate.of(9999,12,31))
//                || r.expiryDate()!=null && (r.expiryDate().isBefore(r.receivedDate()) || r.expiryDate().isAfter(LocalDate.of(9999,12,31))))
//            throw new IllegalArgumentException("Invalid received/expiry date");
//        text(r.batch(),100,true);text(r.varianceReason(),500,false);text(r.note(),2000,false);
//    }
//    private static void text(String s,int max,boolean required) {
//        if(required && (s==null || s.isBlank()) || s!=null && s.length()>max) throw new IllegalArgumentException("Invalid text field, max "+max);
//    }
//    private void duplicate(long shop,long item,String batch,long excluding) {
//        conflict(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_receivings where shop_id=? and item_id=? and normalized_batch=upper(trim(?)) and status<>'CANCELLED' and id<>?)",Boolean.class,shop,item,batch,excluding)),"An active receipt already exists for this source and batch");
//    }
//    private ObjectNode row(long shop,long id,boolean locked) {
//        var rows=db.query("select row_to_json(r)::text from factory_receivings r where shop_id=? and id=?"+(locked?" for update":""),(rs,n)->(ObjectNode)tree(rs.getString(1)),shop,id);
//        if(rows.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Receiving not found");
//        return rows.getFirst();
//    }
//    private String saleUnit(CostingItem item) {
//        String label=item.getInputs().unitName(); return label==null || label.isBlank()?"finished package":label.strip();
//    }
//    private ObjectNode response(ObjectNode row) {
//        // Stable camelCase wire format; BigDecimal values remain JSON numbers.
//        ObjectNode result=json.createObjectNode();
//        row.fields().forEachRemaining(e->{
//            String[] words=e.getKey().split("_");StringBuilder name=new StringBuilder(words[0]);
//            for(int n=1;n<words.length;n++) name.append(Character.toUpperCase(words[n].charAt(0))).append(words[n].substring(1));
//            if(e.getKey().endsWith("_at") && !e.getValue().isNull()) result.put(name.toString(),OffsetDateTime.parse(e.getValue().asText()).toInstant().toString());
//            else result.set(name.toString(),e.getValue());
//        });
//        result.remove("normalizedBatch");
//        result.set("costingSheetId",result.remove("sheetId"));
//        result.set("costingItemId",result.remove("itemId"));
//        return result;
//    }
//    public JsonNode create(Authentication auth,String key,Save r) {
//        var p=owner(auth);
//        return retry(p.shopId(),"CREATE",key,r,()->{
//            var i=source(p.shopId(),r.costingSheetId(),r.costingItemId(),r.sourceVersion());
//            var s=i.getSheet();var expected=i.getSnapshot().values().get("saleUnits");
//            validate(r,expected);location(p.shopId(),r.warehouseId(),r.locationId());duplicate(p.shopId(),i.getId(),r.batch(),0);
//            ObjectNode snapshot=json.createObjectNode();
//            snapshot.put("calculationVersion",s.getCalculationVersion());
//            snapshot.put("productName",i.getInputs().product());snapshot.put("productType",i.getInputs().productType().name());
//            snapshot.set("packageSize",json.valueToTree(i.getInputs().packGrams()));
//            String saleUnit=switch(i.getInputs().productType()) { case WEIGHT -> "g"; case VOLUME -> "ml"; default -> "unit"; };
//            snapshot.put("packageSizeUnit",saleUnit);snapshot.put("saleUnit",saleUnit(i));
//            snapshot.set("inputs",json.valueToTree(i.getInputs()));snapshot.set("calculation",json.valueToTree(i.getSnapshot()));
//            snapshot.put("packagedPhotoUrl",i.getPackagedImageStorageKey()==null?null:"/api/factory/costings/"+s.getId()+"/items/"+i.getId()+"/images/PACKAGED");
//            Long id=db.queryForObject("insert into factory_receivings(shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,variance_reason,batch,warehouse_id,location_id,received_date,expiry_date,note,created_by,updated_by) values(?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",Long.class,
//                    p.shopId(),s.getId(),i.getId(),s.getVersion(),encode(snapshot),"FC-"+s.getId()+"-"+i.getId(),expected,r.actualQuantity(),i.getSnapshot().values().get("costPerUnit"),s.getCurrencyCode(),saleUnit(i),r.varianceReason(),r.batch().strip(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.note(),p.accountId(),p.accountId());
//            return response(row(p.shopId(),id,false));
//        });
//    }
//    public JsonNode get(Authentication a,long id) { return response(row(owner(a).shopId(),id,false)); }
//    private void draft(ObjectNode row,Long version) {
//        conflict(!row.path("status").asText().equals("DRAFT"),"Only draft receipts may change");
//        conflict(version==null || version<0 || row.path("version").asLong()!=version,"Receiving changed; reload before retrying");
//    }
//    public JsonNode update(Authentication a,long id,Save r) {
//        var p=owner(a);lock(p.shopId());var old=row(p.shopId(),id,true);draft(old,r.version());
//        conflict(!Objects.equals(r.costingSheetId(),old.path("sheet_id").asLong()) || !Objects.equals(r.costingItemId(),old.path("item_id").asLong()) || !Objects.equals(r.sourceVersion(),old.path("source_version").asLong()),"Receipt source cannot change");
//        validate(r,old.path("expected_quantity").decimalValue());location(p.shopId(),r.warehouseId(),r.locationId());duplicate(p.shopId(),r.costingItemId(),r.batch(),id);
//        int changed=db.update("update factory_receivings set actual_quantity=?,variance_reason=?,batch=?,warehouse_id=?,location_id=?,received_date=?,expiry_date=?,note=?,updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=? and version=?",r.actualQuantity(),r.varianceReason(),r.batch().strip(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.note(),p.accountId(),p.shopId(),id,r.version());
//        conflict(changed!=1,"Receiving changed; reload");return response(row(p.shopId(),id,false));
//    }
//    public JsonNode confirm(Authentication a,long id,String key,Version request) {
//        var p=owner(a);
//        return retry(p.shopId(),"CONFIRM",key,Map.of("id",id,"version",request.version()),()->{
//            var r=row(p.shopId(),id,true);draft(r,request.version());
//            source(p.shopId(),r.path("sheet_id").asLong(),r.path("item_id").asLong(),r.path("source_version").asLong());
//            location(p.shopId(),r.path("warehouse_id").asLong(),r.path("location_id").asLong());
//            db.update("insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(?,?,?,?)",p.shopId(),id,r.path("actual_quantity").decimalValue(),p.accountId());
//            int changed=db.update("insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) select shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,normalized_batch,currency,sale_unit,actual_quantity from factory_receivings where shop_id=? and id=? on conflict(shop_id,item_id,source_version,warehouse_id,location_id,batch) do update set quantity=factory_finished_balances.quantity+excluded.quantity where factory_finished_balances.currency=excluded.currency and factory_finished_balances.sale_unit=excluded.sale_unit",p.shopId(),id);
//            conflict(changed!=1,"Stock currency or unit mismatch");
//            db.update("update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=?,updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.accountId(),p.shopId(),id);
//            return response(row(p.shopId(),id,false));
//        });
//    }
//    public JsonNode cancel(Authentication a,long id,Version request) {
//        var p=owner(a);lock(p.shopId());draft(row(p.shopId(),id,true),request.version());
//        db.update("update factory_receivings set status='CANCELLED',updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.shopId(),id);
//        return response(row(p.shopId(),id,false));
//    }
//    public Page<JsonNode> history(Authentication a,int page,int size,Status status,LocalDate from,LocalDate to,String number,String barcode,String batch) {
//        long shop=owner(a).shopId();
//        if(page<0 || size<1 || size>100 || from!=null && to!=null && from.isAfter(to)) throw new IllegalArgumentException("Invalid pagination/date range");
//        text(number,40,false);text(barcode,100,false);text(batch,100,false);
//        StringBuilder where=new StringBuilder(" where shop_id=?");List<Object> args=new ArrayList<>(List.of(shop));
//        if(status!=null){where.append(" and status=?");args.add(status.name());}
//        if(from!=null){where.append(" and received_date>=?");args.add(from);}
//        if(to!=null){where.append(" and received_date<=?");args.add(to);}
//        for(var filter:List.of(new String[]{"receiving_number",number},new String[]{"barcode",barcode},new String[]{"normalized_batch",batch}))
//            if(filter[1]!=null && !filter[1].isBlank()) {where.append(" and strpos(upper("+filter[0]+"),upper(?))>0");args.add(filter[1]);}
//        long total=db.queryForObject("select count(*) from factory_receivings"+where,Long.class,args.toArray());
//        args.add(size);args.add((long)page*size);
//        var rows=db.query("select row_to_json(r)::text from factory_receivings r"+where+" order by received_date desc,id desc limit ? offset ?",(rs,n)->(JsonNode)response((ObjectNode)tree(rs.getString(1))),args.toArray());
//        return new PageImpl<>(rows,PageRequest.of(page,size),total);
//    }
//    public JsonNode lookup(Authentication a,String barcode) {
//        var p=owner(a);
//        if(barcode==null || !barcode.matches("FC-[1-9][0-9]{0,17}-[1-9][0-9]{0,17}")) throw new IllegalArgumentException("Invalid internal barcode");
//        var parts=barcode.split("-");var i=source(p.shopId(),Long.parseLong(parts[1]),Long.parseLong(parts[2]),null);
//        ObjectNode result=json.createObjectNode();result.put("costingSheetId",i.getSheet().getId());result.put("costingItemId",i.getId());result.put("sourceVersion",i.getSheet().getVersion());
//        result.put("barcode",barcode);result.put("productName",i.getInputs().product());result.put("productType",i.getInputs().productType().name());
//        result.set("packageSize",json.valueToTree(i.getInputs().packGrams()));result.put("packageSizeUnit",switch(i.getInputs().productType()) {case WEIGHT -> "g"; case VOLUME -> "ml"; default -> "unit";});result.put("saleUnit",saleUnit(i));
//        result.set("expectedQuantity",json.valueToTree(i.getSnapshot().values().get("saleUnits")));result.set("costPerUnit",json.valueToTree(i.getSnapshot().values().get("costPerUnit")));result.put("currency",i.getSheet().getCurrencyCode());
//        result.put("packagedPhotoUrl",i.getPackagedImageStorageKey()==null?null:"/api/factory/costings/"+i.getSheet().getId()+"/items/"+i.getId()+"/images/PACKAGED");
//        result.set("previousConfirmedQuantity",json.valueToTree(db.queryForObject("select coalesce(sum(actual_quantity),0) from factory_receivings where shop_id=? and item_id=? and status='CONFIRMED'",BigDecimal.class,p.shopId(),i.getId())));
//        result.set("previousReceipts",json.valueToTree(db.queryForList("select id,receiving_number,batch,actual_quantity,received_date from factory_receivings where shop_id=? and item_id=? and status='CONFIRMED' order by id",p.shopId(),i.getId())));
//        return result;
//    }
//    public List<Map<String,Object>> warehouses(Authentication a) { return db.queryForList("select id,name,active from factory_warehouses where shop_id=? order by id",owner(a).shopId()); }
//    public List<Map<String,Object>> locations(Authentication a,long warehouse) { return db.queryForList("select id,name,active from factory_locations where shop_id=? and warehouse_id=? order by id",owner(a).shopId(),warehouse); }
//    public Map<String,Object> warehouse(Authentication a,Long id,Place place) {
//        var p=owner(a);text(place.name(),200,true);lock(p.shopId());
//        if(id==null) id=db.queryForObject("insert into factory_warehouses(shop_id,name,active) values(?,?,?) returning id",Long.class,p.shopId(),place.name().strip(),place.active());
//        else if(db.update("update factory_warehouses set name=?,active=? where shop_id=? and id=?",place.name().strip(),place.active(),p.shopId(),id)!=1) throw error(HttpStatus.NOT_FOUND,"Warehouse not found");
//        return Map.of("id",id,"name",place.name().strip(),"active",place.active());
//    }
//    public Map<String,Object> location(Authentication a,long warehouse,Long id,Place place) {
//        var p=owner(a);text(place.name(),200,true);lock(p.shopId());
//        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_warehouses where shop_id=? and id=?)",Boolean.class,p.shopId(),warehouse))) throw error(HttpStatus.NOT_FOUND,"Warehouse not found");
//        if(id==null) id=db.queryForObject("insert into factory_locations(shop_id,warehouse_id,name,active) values(?,?,?,?) returning id",Long.class,p.shopId(),warehouse,place.name().strip(),place.active());
//        else if(db.update("update factory_locations set name=?,active=? where shop_id=? and warehouse_id=? and id=?",place.name().strip(),place.active(),p.shopId(),warehouse,id)!=1) throw error(HttpStatus.NOT_FOUND,"Location not found");
//        return Map.of("id",id,"warehouseId",warehouse,"name",place.name().strip(),"active",place.active());
//    }
//    public List<Map<String,Object>> balances(Authentication a) { return db.queryForList("select * from factory_finished_balances where shop_id=? order by item_id,location_id,batch",owner(a).shopId()); }
//    public List<Map<String,Object>> movements(Authentication a,long receipt) { long shop=owner(a).shopId();row(shop,receipt,false);return db.queryForList("select * from factory_finished_movements where shop_id=? and receiving_id=?",shop,receipt); }
//}
//
//
//
//





package com.binhlaig.pos.factory.receiving;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.factory.costing.*;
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
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static com.binhlaig.pos.factory.receiving.ReceivingDtos.*;

/** PostgreSQL ledger operations share the JPA transaction manager's datasource/transaction. */
@Service @RequiredArgsConstructor @Transactional
public class ReceivingService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final CostingRepository sheets;
    private final UserRepository users;
    private final ShopRepository shops;

    private AccountPrincipal owner(Authentication auth) {
        var p=AccountPrincipal.require(auth);
        if(p.requireUser(users).getRole()!=Role.ADMIN || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
                || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->error(HttpStatus.FORBIDDEN,"Shop unavailable")).getBusinessType()))
            throw error(HttpStatus.FORBIDDEN,"Factory owner required");
        return p;
    }
    private static ResponseStatusException error(HttpStatus s,String m) { return new ResponseStatusException(s,m); }
    private static void conflict(boolean condition,String message) { if(condition) throw error(HttpStatus.CONFLICT,message); }
    private JsonNode tree(String value) {
        try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value); } catch(Exception e) { throw new IllegalStateException("Invalid stored JSON",e); }
    }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Invalid request",e); }
    }
    // Serialize receiving writes within one shop, including retries with changed batch values.
    // PostgreSQL transaction locks release on both commit and rollback, across app instances.
    private void lock(long shop) { db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop); }
    private JsonNode retry(long shop,String operation,String key,Object payload,Supplier<JsonNode> action) {
        if(key==null || !key.matches("[A-Za-z0-9._:-]{8,128}")) throw new IllegalArgumentException("Idempotency-Key required: 8..128 ASCII letters, digits, . _ : -");
        lock(shop);
        String body=encode(payload);
        var previous=db.queryForList("select payload::text,response::text from factory_receiving_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
        if(!previous.isEmpty()) {
            var row=previous.getFirst();
            conflict(!tree((String)row.get("payload")).equals(tree(body)),"Idempotency key reused with different payload");
            return tree((String)row.get("response"));
        }
        JsonNode result=action.get();
        db.update("insert into factory_receiving_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,body,encode(result));
        return result;
    }
    private CostingItem source(long shop,long sheet,long item,Long version) {
        // Shared sheet lock prevents concurrent source deletion/version mutation until commit.
        var locked=db.queryForList("select id from factory_costing_sheets where id=? and shop_id=? for share",sheet,shop);
        if(locked.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Costing source not found");
        var s=sheets.findByIdAndShopId(sheet,shop).orElseThrow(()->error(HttpStatus.NOT_FOUND,"Costing source not found"));
        var i=s.getItems().stream().filter(x->x.getId()==item).findFirst().orElseThrow(()->error(HttpStatus.NOT_FOUND,"Costing source not found"));
        conflict(s.getStatus()!=CostingSheet.Status.FINALIZED,"Finalized costing source required");
        conflict(version!=null && !version.equals(s.getVersion()),"Costing source changed; reload source");
        var r=i.getSnapshot();
        conflict(r==null || !r.ready() || r.values()==null,"Complete costing calculation required");
        var q=r.values().get("saleUnits"); var c=r.values().get("costPerUnit");
        conflict(q==null || q.signum()<=0 || q.stripTrailingZeros().scale()>0 || q.precision()>24
                || c==null || c.signum()<0 || c.compareTo(BigDecimal.TEN.pow(30))>=0 || c.scale()>64 || c.precision()>34,"Invalid finished quantity or cost");
        return i;
    }
    private void location(long shop,long warehouse,long location) {
        var rows=db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.id=l.warehouse_id and w.shop_id=l.shop_id where l.shop_id=? and l.warehouse_id=? and l.id=? and l.active and w.active for share of l,w",shop,warehouse,location);
        if(rows.isEmpty()) throw new IllegalArgumentException("Active warehouse and storage location required");
    }
    static void validate(Save r,BigDecimal expected) {
        if(r.actualQuantity()==null || r.actualQuantity().signum()<=0 || r.actualQuantity().stripTrailingZeros().scale()>0 || r.actualQuantity().precision()>24)
            throw new IllegalArgumentException("Actual quantity must be a positive whole number, max 24 digits");
        if(r.actualQuantity().compareTo(expected)!=0 && (r.varianceReason()==null || r.varianceReason().isBlank()))
            throw new IllegalArgumentException("Variance reason required when quantities differ");
        if(r.receivedDate()==null || r.receivedDate().isBefore(LocalDate.of(1900,1,1)) || r.receivedDate().isAfter(LocalDate.of(9999,12,31))
                || r.expiryDate()!=null && (r.expiryDate().isBefore(r.receivedDate()) || r.expiryDate().isAfter(LocalDate.of(9999,12,31))))
            throw new IllegalArgumentException("Invalid received/expiry date");
        text(r.batch(),100,true);text(r.varianceReason(),500,false);text(r.note(),2000,false);
    }
    private static void text(String s,int max,boolean required) {
        if(required && (s==null || s.isBlank()) || s!=null && s.length()>max) throw new IllegalArgumentException("Invalid text field, max "+max);
    }
    private void duplicate(long shop,long item,String batch,long excluding) {
        // One active receiving record per Costing source item. The shop advisory
        // lock in create/update serializes this check across application instances.
        // Existing duplicate historical records are preserved; do not erase stock history.
        if (excluding == 0) {
            conflict(Boolean.TRUE.equals(db.queryForObject(
                            "select exists(select 1 from factory_receivings where shop_id=? and item_id=? and status<>'CANCELLED')",
                            Boolean.class, shop, item)),
                    "This Costing item already has a receiving record; open its existing draft or confirmed receipt");
        } else {
            // Keep updates to legacy drafts possible; the source identity cannot change.
            conflict(Boolean.TRUE.equals(db.queryForObject(
                            "select exists(select 1 from factory_receivings where shop_id=? and item_id=? and normalized_batch=upper(trim(?)) and status<>'CANCELLED' and id<>?)",
                            Boolean.class, shop, item, batch, excluding)),
                    "An active receipt already exists for this source and batch");
        }
    }
    private ObjectNode row(long shop,long id,boolean locked) {
        var rows=db.query("select row_to_json(r)::text from factory_receivings r where shop_id=? and id=?"+(locked?" for update":""),(rs,n)->(ObjectNode)tree(rs.getString(1)),shop,id);
        if(rows.isEmpty()) throw error(HttpStatus.NOT_FOUND,"Receiving not found");
        return rows.getFirst();
    }
    private String saleUnit(CostingItem item) {
        String label=item.getInputs().unitName(); return label==null || label.isBlank()?"finished package":label.strip();
    }
    private ObjectNode response(ObjectNode row) {
        // Stable camelCase wire format; BigDecimal values remain JSON numbers.
        ObjectNode result=json.createObjectNode();
        row.fields().forEachRemaining(e->{
            String[] words=e.getKey().split("_");StringBuilder name=new StringBuilder(words[0]);
            for(int n=1;n<words.length;n++) name.append(Character.toUpperCase(words[n].charAt(0))).append(words[n].substring(1));
            if(e.getKey().endsWith("_at") && !e.getValue().isNull()) result.put(name.toString(),OffsetDateTime.parse(e.getValue().asText()).toInstant().toString());
            else result.set(name.toString(),e.getValue());
        });
        result.remove("normalizedBatch");
        result.set("costingSheetId",result.remove("sheetId"));
        result.set("costingItemId",result.remove("itemId"));
        return result;
    }
    public JsonNode create(Authentication auth,String key,Save r) {
        var p=owner(auth);
        return retry(p.shopId(),"CREATE",key,r,()->{
            var i=source(p.shopId(),r.costingSheetId(),r.costingItemId(),r.sourceVersion());
            var s=i.getSheet();var expected=i.getSnapshot().values().get("saleUnits");
            validate(r,expected);location(p.shopId(),r.warehouseId(),r.locationId());duplicate(p.shopId(),i.getId(),r.batch(),0);
            ObjectNode snapshot=json.createObjectNode();
            snapshot.put("calculationVersion",s.getCalculationVersion());
            snapshot.put("productName",i.getInputs().product());snapshot.put("productType",i.getInputs().productType().name());
            snapshot.set("packageSize",json.valueToTree(i.getInputs().packGrams()));
            String saleUnit=switch(i.getInputs().productType()) { case WEIGHT -> "g"; case VOLUME -> "ml"; default -> "unit"; };
            snapshot.put("packageSizeUnit",saleUnit);snapshot.put("saleUnit",saleUnit(i));
            snapshot.set("inputs",json.valueToTree(i.getInputs()));snapshot.set("calculation",json.valueToTree(i.getSnapshot()));
            snapshot.put("packagedPhotoUrl",i.getPackagedImageStorageKey()==null?null:"/api/factory/costings/"+s.getId()+"/items/"+i.getId()+"/images/PACKAGED");
            Long id=db.queryForObject("insert into factory_receivings(shop_id,sheet_id,item_id,source_version,snapshot,barcode,expected_quantity,actual_quantity,cost_per_unit,currency,sale_unit,variance_reason,batch,warehouse_id,location_id,received_date,expiry_date,note,created_by,updated_by) values(?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) returning id",Long.class,
                    p.shopId(),s.getId(),i.getId(),s.getVersion(),encode(snapshot),"FC-"+s.getId()+"-"+i.getId(),expected,r.actualQuantity(),i.getSnapshot().values().get("costPerUnit"),s.getCurrencyCode(),saleUnit(i),r.varianceReason(),r.batch().strip(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.note(),p.accountId(),p.accountId());
            return response(row(p.shopId(),id,false));
        });
    }
    public JsonNode get(Authentication a,long id) { return response(row(owner(a).shopId(),id,false)); }
    private void draft(ObjectNode row,Long version) {
        conflict(!row.path("status").asText().equals("DRAFT"),"Only draft receipts may change");
        conflict(version==null || version<0 || row.path("version").asLong()!=version,"Receiving changed; reload before retrying");
    }
    public JsonNode update(Authentication a,long id,Save r) {
        var p=owner(a);lock(p.shopId());var old=row(p.shopId(),id,true);draft(old,r.version());
        conflict(!Objects.equals(r.costingSheetId(),old.path("sheet_id").asLong()) || !Objects.equals(r.costingItemId(),old.path("item_id").asLong()) || !Objects.equals(r.sourceVersion(),old.path("source_version").asLong()),"Receipt source cannot change");
        validate(r,old.path("expected_quantity").decimalValue());location(p.shopId(),r.warehouseId(),r.locationId());duplicate(p.shopId(),r.costingItemId(),r.batch(),id);
        int changed=db.update("update factory_receivings set actual_quantity=?,variance_reason=?,batch=?,warehouse_id=?,location_id=?,received_date=?,expiry_date=?,note=?,updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=? and version=?",r.actualQuantity(),r.varianceReason(),r.batch().strip(),r.warehouseId(),r.locationId(),r.receivedDate(),r.expiryDate(),r.note(),p.accountId(),p.shopId(),id,r.version());
        conflict(changed!=1,"Receiving changed; reload");return response(row(p.shopId(),id,false));
    }
    public JsonNode confirm(Authentication a,long id,String key,Version request) {
        var p=owner(a);
        return retry(p.shopId(),"CONFIRM",key,Map.of("id",id,"version",request.version()),()->{
            var r=row(p.shopId(),id,true);draft(r,request.version());
            conflict(Boolean.TRUE.equals(db.queryForObject(
                            "select exists(select 1 from factory_receivings where shop_id=? and item_id=? and status='CONFIRMED' and id<>?)",
                            Boolean.class, p.shopId(), r.path("item_id").asLong(), id)),
                    "This Costing item has already been received; open its confirmed receipt instead");
            source(p.shopId(),r.path("sheet_id").asLong(),r.path("item_id").asLong(),r.path("source_version").asLong());
            location(p.shopId(),r.path("warehouse_id").asLong(),r.path("location_id").asLong());
            db.update("insert into factory_finished_movements(shop_id,receiving_id,quantity,created_by) values(?,?,?,?)",p.shopId(),id,r.path("actual_quantity").decimalValue(),p.accountId());
            int changed=db.update("insert into factory_finished_balances(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,currency,sale_unit,quantity) select shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,normalized_batch,currency,sale_unit,actual_quantity from factory_receivings where shop_id=? and id=? on conflict(shop_id,item_id,source_version,warehouse_id,location_id,batch) do update set quantity=factory_finished_balances.quantity+excluded.quantity where factory_finished_balances.currency=excluded.currency and factory_finished_balances.sale_unit=excluded.sale_unit",p.shopId(),id);
            conflict(changed!=1,"Stock currency or unit mismatch");
            db.update("update factory_receivings set status='CONFIRMED',confirmed_at=now(),confirmed_by=?,updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.accountId(),p.shopId(),id);
            return response(row(p.shopId(),id,false));
        });
    }
    public JsonNode cancel(Authentication a,long id,Version request) {
        var p=owner(a);lock(p.shopId());draft(row(p.shopId(),id,true),request.version());
        db.update("update factory_receivings set status='CANCELLED',updated_by=?,updated_at=now(),version=version+1 where shop_id=? and id=?",p.accountId(),p.shopId(),id);
        return response(row(p.shopId(),id,false));
    }
    public Page<JsonNode> history(Authentication a,int page,int size,Status status,LocalDate from,LocalDate to,String number,String barcode,String batch) {
        long shop=owner(a).shopId();
        if(page<0 || size<1 || size>100 || from!=null && to!=null && from.isAfter(to)) throw new IllegalArgumentException("Invalid pagination/date range");
        text(number,40,false);text(barcode,100,false);text(batch,100,false);
        StringBuilder where=new StringBuilder(" where shop_id=?");List<Object> args=new ArrayList<>(List.of(shop));
        if(status!=null){where.append(" and status=?");args.add(status.name());}
        if(from!=null){where.append(" and received_date>=?");args.add(from);}
        if(to!=null){where.append(" and received_date<=?");args.add(to);}
        for(var filter:List.of(new String[]{"receiving_number",number},new String[]{"barcode",barcode},new String[]{"normalized_batch",batch}))
            if(filter[1]!=null && !filter[1].isBlank()) {where.append(" and strpos(upper("+filter[0]+"),upper(?))>0");args.add(filter[1]);}
        long total=db.queryForObject("select count(*) from factory_receivings"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var rows=db.query("select row_to_json(r)::text from factory_receivings r"+where+" order by received_date desc,id desc limit ? offset ?",(rs,n)->(JsonNode)response((ObjectNode)tree(rs.getString(1))),args.toArray());
        return new PageImpl<>(rows,PageRequest.of(page,size),total);
    }
    public JsonNode lookup(Authentication a,String barcode) {
        var p=owner(a);
        if(barcode==null || !barcode.matches("FC-[1-9][0-9]{0,17}-[1-9][0-9]{0,17}")) throw new IllegalArgumentException("Invalid internal barcode");
        var parts=barcode.split("-");var i=source(p.shopId(),Long.parseLong(parts[1]),Long.parseLong(parts[2]),null);
        ObjectNode result=json.createObjectNode();result.put("costingSheetId",i.getSheet().getId());result.put("costingItemId",i.getId());result.put("sourceVersion",i.getSheet().getVersion());
        result.put("barcode",barcode);result.put("productName",i.getInputs().product());result.put("productType",i.getInputs().productType().name());
        result.set("packageSize",json.valueToTree(i.getInputs().packGrams()));result.put("packageSizeUnit",switch(i.getInputs().productType()) {case WEIGHT -> "g"; case VOLUME -> "ml"; default -> "unit";});result.put("saleUnit",saleUnit(i));
        result.set("expectedQuantity",json.valueToTree(i.getSnapshot().values().get("saleUnits")));result.set("costPerUnit",json.valueToTree(i.getSnapshot().values().get("costPerUnit")));result.put("currency",i.getSheet().getCurrencyCode());
        result.put("packagedPhotoUrl",i.getPackagedImageStorageKey()==null?null:"/api/factory/costings/"+i.getSheet().getId()+"/items/"+i.getId()+"/images/PACKAGED");
        result.set("previousConfirmedQuantity",json.valueToTree(db.queryForObject("select coalesce(sum(actual_quantity),0) from factory_receivings where shop_id=? and item_id=? and status='CONFIRMED'",BigDecimal.class,p.shopId(),i.getId())));
        result.set("previousReceipts",json.valueToTree(db.queryForList("select id,receiving_number,batch,actual_quantity,received_date from factory_receivings where shop_id=? and item_id=? and status='CONFIRMED' order by id",p.shopId(),i.getId())));
        return result;
    }
    public List<Map<String,Object>> warehouses(Authentication a) { return db.queryForList("select id,name,active from factory_warehouses where shop_id=? order by id",owner(a).shopId()); }
    public List<Map<String,Object>> locations(Authentication a,long warehouse) { return db.queryForList("select id,name,active from factory_locations where shop_id=? and warehouse_id=? order by id",owner(a).shopId(),warehouse); }
    public Map<String,Object> warehouse(Authentication a,Long id,Place place) {
        var p=owner(a);text(place.name(),200,true);lock(p.shopId());
        if(id==null) id=db.queryForObject("insert into factory_warehouses(shop_id,name,active) values(?,?,?) returning id",Long.class,p.shopId(),place.name().strip(),place.active());
        else if(db.update("update factory_warehouses set name=?,active=? where shop_id=? and id=?",place.name().strip(),place.active(),p.shopId(),id)!=1) throw error(HttpStatus.NOT_FOUND,"Warehouse not found");
        return Map.of("id",id,"name",place.name().strip(),"active",place.active());
    }
    public Map<String,Object> location(Authentication a,long warehouse,Long id,Place place) {
        var p=owner(a);text(place.name(),200,true);lock(p.shopId());
        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_warehouses where shop_id=? and id=?)",Boolean.class,p.shopId(),warehouse))) throw error(HttpStatus.NOT_FOUND,"Warehouse not found");
        if(id==null) id=db.queryForObject("insert into factory_locations(shop_id,warehouse_id,name,active) values(?,?,?,?) returning id",Long.class,p.shopId(),warehouse,place.name().strip(),place.active());
        else if(db.update("update factory_locations set name=?,active=? where shop_id=? and warehouse_id=? and id=?",place.name().strip(),place.active(),p.shopId(),warehouse,id)!=1) throw error(HttpStatus.NOT_FOUND,"Location not found");
        return Map.of("id",id,"warehouseId",warehouse,"name",place.name().strip(),"active",place.active());
    }
    public List<Map<String,Object>> balances(Authentication a) { return db.queryForList("select * from factory_finished_balances where shop_id=? order by item_id,location_id,batch",owner(a).shopId()); }
    public List<Map<String,Object>> movements(Authentication a,long receipt) { long shop=owner(a).shopId();row(shop,receipt,false);return db.queryForList("select * from factory_finished_movements where shop_id=? and receiving_id=?",shop,receipt); }
}





