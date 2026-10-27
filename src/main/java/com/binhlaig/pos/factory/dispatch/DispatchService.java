package com.binhlaig.pos.factory.dispatch;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import lombok.RequiredArgsConstructor;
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

/** Dispatch consumes the existing order reservation. Only database movement triggers
 * change balances; Java never subtracts the same shipment a second time. */
@Service @RequiredArgsConstructor @Transactional
public class DispatchService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final UserRepository users;
    private final ShopRepository shops;

    public record Line(String orderLineReference, BigDecimal quantity) {}
    public record Save(UUID orderId, Long orderVersion, Long fulfillmentRevision,
                       LocalDate dispatchDate, String responsibleName, String phone, String vehicle, String note,
                       Long version, UUID clientDraftId, List<Line> lines) {}
    public record Version(Long version, Long orderVersion, Long fulfillmentRevision) {}
    public record Filters(UUID orderId, UUID buyerId, String search, String barcode,
                          LocalDate from, LocalDate to, String status, int page, int size) {}
    public static class Conflict extends RuntimeException {
        public final String code;
        public final Object details;
        public Conflict(String code, Object details) { super(code); this.code=code; this.details=details; }
    }
    static void check(boolean condition, String code, Object details) {
        if(condition) throw new Conflict(code,details);
    }
    AccountPrincipal owner(Authentication auth) {
        var p=AccountPrincipal.require(auth);
        if(p.requireUser(users).getRole()!=Role.ADMIN || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
                || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->new ResponseStatusException(HttpStatus.FORBIDDEN)).getBusinessType()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory owner required");
        return p;
    }
    void lock(long shop) { db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop); }
    String encode(Object value) {
        try { return json.writeValueAsString(value); } catch(Exception e) { throw new IllegalArgumentException("Invalid request",e); }
    }
    JsonNode tree(String value) {
        try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(DeserializationFeature.USE_LONG_FOR_INTS).readTree(value); }
        catch(Exception e) { throw new IllegalStateException("Invalid stored JSON",e); }
    }
    static String text(String value,int max,boolean required) {
        if(required&&(value==null||value.isBlank()) || value!=null&&value.length()>max)
            throw new IllegalArgumentException("Invalid text field, maximum "+max);
        return value==null?null:value.strip();
    }
    static void sameVersion(Long supplied,long current,String code) {
        if(supplied==null||supplied<0) throw new IllegalArgumentException("Nonnegative version/revision required");
        check(supplied!=current,code,Map.of("currentVersion",current));
    }
    static void date(LocalDate value) {
        if(value==null||value.getYear()<1900||value.getYear()>9999) throw new IllegalArgumentException("Invalid dispatch date");
    }
    static BigDecimal quantity(BigDecimal value) {
        if(value==null||value.signum()<=0||value.precision()>60||Math.abs(value.scale())>64
                ||value.stripTrailingZeros().scale()>0||value.compareTo(BigDecimal.TEN.pow(24))>=0)
            throw new IllegalArgumentException("Quantity must be positive whole packages below 1e24");
        return new BigDecimal(value.toBigIntegerExact());
    }
    static String key(JsonNode line) {
        return line.path("costingItemId").asLong()+":"+line.path("sourceVersion").asLong()+":"
                +line.path("warehouseId").asLong()+":"+line.path("locationId").asLong()+":"+line.path("batch").asText();
    }
    Map<String,Object> order(long shop,UUID id,boolean write) {
        if(id==null) throw new IllegalArgumentException("orderId required");
        var rows=db.queryForList("select *,document::text as body from factory_orders where shop_id=? and id=? for "+(write?"update":"share"),shop,id);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found");
        return rows.getFirst();
    }
    static void confirmedOrder(Map<String,Object> order) {
        check(!"CONFIRMED".equals(order.get("status")),"ORDER_NOT_CONFIRMED",Map.of("status",order.get("status")));
    }
    long revision(long shop,UUID id) {
        return db.queryForObject("select revision from factory_order_fulfillments where shop_id=? and order_id=?",Long.class,shop,id);
    }
    ObjectNode source(long shop,Map<String,Object> order) {
        confirmedOrder(order);
        UUID id=(UUID)order.get("id");
        var doc=(ObjectNode)tree((String)order.get("body"));
        ObjectNode result=json.createObjectNode();
        result.put("orderId",id.toString());result.put("orderNumber",(String)order.get("order_number"));
        result.put("orderStatus","CONFIRMED");result.put("orderVersion",((Number)order.get("version")).longValue());
        result.put("fulfillmentRevision",revision(shop,id));
        for(String f:List.of("buyerId","customer","deliveryDate","phone","address","note","currency","total")) result.set(f,doc.path(f));
        var output=result.putArray("lines");
        BigDecimal orderedTotal=BigDecimal.ZERO,dispatchedTotal=BigDecimal.ZERO;
        for(var accepted:doc.path("lines")) {
            var line=((ObjectNode)accepted).deepCopy();String ref=key(accepted);
            var values=db.queryForMap("select r.quantity,r.consumed_quantity,case when r.released_at is null then r.quantity-r.consumed_quantity else 0 end as outstanding,"+
                    "(select coalesce(sum(m.quantity),0) from factory_dispatch_movements m join factory_dispatches d on d.shop_id=m.shop_id and d.id=m.dispatch_id and d.status='CONFIRMED' where m.shop_id=r.shop_id and m.order_id=r.order_id and m.item_id=r.item_id and m.source_version=r.source_version and m.warehouse_id=r.warehouse_id and m.location_id=r.location_id and m.batch=r.batch) as dispatched "+
                    "from factory_order_reservations r where r.shop_id=? and r.order_id=? and r.item_id=? and r.source_version=? and r.warehouse_id=? and r.location_id=? and r.batch=?",
                    shop,id,accepted.path("costingItemId").asLong(),accepted.path("sourceVersion").asLong(),accepted.path("warehouseId").asLong(),accepted.path("locationId").asLong(),accepted.path("batch").asText());
            var ordered=new BigDecimal(accepted.path("quantity").asText());var dispatched=(BigDecimal)values.get("dispatched");
            check(ordered.compareTo((BigDecimal)values.get("quantity"))!=0 || dispatched.compareTo((BigDecimal)values.get("consumed_quantity"))!=0,
                    "RESERVATION_HISTORY_MISMATCH",Map.of("stockReference",ref));
            line.put("orderLineReference",ref);line.put("stockReference",ref);
            line.put("orderedQuantity",ordered.toPlainString());line.put("dispatchedQuantity",dispatched.toPlainString());
            line.put("remainingToDispatchQuantity",ordered.subtract(dispatched).toPlainString());
            line.put("outstandingReservedQuantity",((BigDecimal)values.get("outstanding")).toPlainString());
            output.add(line);orderedTotal=orderedTotal.add(ordered);dispatchedTotal=dispatchedTotal.add(dispatched);
        }
        result.put("fulfillmentStatus",dispatchedTotal.signum()==0?"NOT_DISPATCHED":dispatchedTotal.compareTo(orderedTotal)==0?"DISPATCHED":"PARTIALLY_DISPATCHED");
        return result;
    }
    public JsonNode source(Authentication auth,UUID id) {
        long shop=owner(auth).shopId();return source(shop,order(shop,id,false));
    }
    /** Lock the parent first, then the draft. Its order reference is immutable. */
    Map<String,Object> dispatch(long shop,UUID id,boolean write) {
        var rows=db.queryForList("select order_id from factory_dispatches where shop_id=? and id=?",shop,id);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Dispatch not found");
        order(shop,(UUID)rows.getFirst().get("order_id"),write);
        return db.queryForMap("select *,order_snapshot::text as body from factory_dispatches where shop_id=? and id=? for "+(write?"update":"share"),shop,id);
    }
    ObjectNode response(long shop,Map<String,Object> row) {
        var result=json.createObjectNode();
        for(var pair:List.of(new String[]{"id","id"},new String[]{"order_id","orderId"},new String[]{"dispatch_number","dispatchNumber"},
                new String[]{"status","status"},new String[]{"version","version"},new String[]{"order_version","orderVersion"},
                new String[]{"fulfillment_revision","fulfillmentRevision"},new String[]{"client_draft_id","clientDraftId"},
                new String[]{"dispatch_date","dispatchDate"},new String[]{"responsible_name","responsibleName"},new String[]{"phone","phone"},
                new String[]{"vehicle","vehicle"},new String[]{"note","note"},new String[]{"created_by","createdBy"},new String[]{"updated_by","updatedBy"},
                new String[]{"created_at","createdAt"},new String[]{"updated_at","updatedAt"},new String[]{"confirmed_at","confirmedAt"},new String[]{"confirmed_by","confirmedBy"})) {
            Object v=row.get(pair[0]);
            if(v==null) result.putNull(pair[1]);
            else if(v instanceof java.sql.Timestamp timestamp) result.put(pair[1],timestamp.toInstant().toString());
            else if(v instanceof java.time.OffsetDateTime timestamp) result.put(pair[1],timestamp.toInstant().toString());
            else if(v instanceof Number) result.put(pair[1],((Number)v).longValue());
            else result.put(pair[1],v.toString());
        }
        result.set("orderSnapshot",tree((String)row.get("body")));
        if("CONFIRMED".equals(row.get("status"))) result.put("confirmedFulfillmentRevision",((Number)row.get("fulfillment_revision")).longValue()+1);
        else result.putNull("confirmedFulfillmentRevision");
        var lines=result.putArray("lines");BigDecimal total=BigDecimal.ZERO;
        var stored=db.queryForList("select *,snapshot::text as body from factory_dispatch_lines where shop_id=? and dispatch_id=? order by item_id,source_version,warehouse_id,location_id,batch",shop,row.get("id"));
        for(var r:stored) {
            var line=(ObjectNode)tree((String)r.get("body"));var qty=(BigDecimal)r.get("quantity");
            String ref=key(line);line.put("orderLineReference",ref);line.put("stockReference",ref);
            line.set("orderedQuantity",line.path("quantity"));line.put("quantity",qty.toPlainString());
            var amount=qty.multiply(new BigDecimal(line.path("unitPrice").asText()));line.put("lineTotal",amount.toPlainString());
            total=total.add(amount);lines.add(line);
        }
        result.put("currency",result.path("orderSnapshot").path("currency").asText());result.put("total",total.toPlainString());
        return result;
    }
    public JsonNode get(Authentication auth,UUID id) {
        long shop=owner(auth).shopId();return response(shop,dispatch(shop,id,false));
    }
    JsonNode retry(long shop,String operation,String key,Object request,Supplier<JsonNode> action) {
        if(key==null||!key.matches("[A-Za-z0-9._:-]{8,128}")) throw new IllegalArgumentException("Idempotency-Key requires 8..128 ASCII letters, digits, . _ : -");
        lock(shop);var payload=tree(encode(request));
        var previous=db.queryForList("select payload::text,response::text from factory_dispatch_idempotency where shop_id=? and operation=? and key=?",shop,operation,key);
        if(!previous.isEmpty()) {
            var row=previous.getFirst();check(!payload.equals(tree((String)row.get("payload"))),"IDEMPOTENCY_CONFLICT",Map.of("operation",operation));
            return tree((String)row.get("response"));
        }
        var result=action.get();db.update("insert into factory_dispatch_idempotency(shop_id,operation,key,payload,response) values(?,?,?,?::jsonb,?::jsonb)",shop,operation,key,encode(payload),encode(result));
        return result;
    }
    List<ObjectNode> validate(long shop,Map<String,Object> order,Save request) {
        if(request==null) throw new IllegalArgumentException("Request required");
        confirmedOrder(order);sameVersion(request.orderVersion(),((Number)order.get("version")).longValue(),"STALE_ORDER_VERSION");
        var source=source(shop,order);sameVersion(request.fulfillmentRevision(),source.path("fulfillmentRevision").asLong(),"STALE_FULFILLMENT_REVISION");
        date(request.dispatchDate());text(request.responsibleName(),200,true);text(request.phone(),50,false);text(request.vehicle(),100,false);text(request.note(),2000,false);
        if(request.lines()==null||request.lines().isEmpty()||request.lines().size()>100) throw new IllegalArgumentException("Require 1..100 Dispatch lines");
        Map<String,JsonNode> available=new HashMap<>();source.path("lines").forEach(l->available.put(l.path("orderLineReference").asText(),l));
        Map<String,JsonNode> accepted=new HashMap<>();tree((String)order.get("body")).path("lines").forEach(l->accepted.put(key(l),l));
        Set<String> seen=new HashSet<>();List<ObjectNode> lines=new ArrayList<>();
        for(var input:request.lines()) {
            if(input==null) throw new IllegalArgumentException("Invalid line");
            String ref=text(input.orderLineReference(),200,true);if(!seen.add(ref)) throw new IllegalArgumentException("Duplicate stock key");
            var progress=available.get(ref);check(progress==null,"FOREIGN_ORDER_LINE",Map.of("orderLineReference",ref));
            var qty=quantity(input.quantity());validateRemaining(progress,qty);
            var line=((ObjectNode)accepted.get(ref)).deepCopy();line.put("dispatchQuantity",qty.toPlainString());lines.add(line);
        }
        return lines;
    }
    static void validateRemaining(JsonNode progress,BigDecimal qty) {
        check(qty.compareTo(new BigDecimal(progress.path("remainingToDispatchQuantity").asText()))>0,"OVER_DISPATCH",Map.of("orderLineReference",progress.path("orderLineReference").asText(),"remainingQuantity",progress.path("remainingToDispatchQuantity").asText()));
        check(qty.compareTo(new BigDecimal(progress.path("outstandingReservedQuantity").asText()))>0,"RESERVATION_SHORTAGE",Map.of("orderLineReference",progress.path("orderLineReference").asText(),"outstandingReservedQuantity",progress.path("outstandingReservedQuantity").asText()));
    }
    void lines(long shop,UUID id,UUID orderId,List<ObjectNode> lines) {
        for(var line:lines) {
            String qty=line.path("dispatchQuantity").asText();line.remove("dispatchQuantity");
            db.update("insert into factory_dispatch_lines(shop_id,dispatch_id,order_id,item_id,source_version,warehouse_id,location_id,batch,quantity,snapshot) values(?,?,?,?,?,?,?,?,?,?::jsonb)",
                    shop,id,orderId,line.path("costingItemId").asLong(),line.path("sourceVersion").asLong(),line.path("warehouseId").asLong(),line.path("locationId").asLong(),line.path("batch").asText(),new BigDecimal(qty),encode(line));
        }
    }
    public JsonNode create(Authentication auth,String key,Save request) {
        var p=owner(auth);return retry(p.shopId(),"CREATE",key,request,()->{
            if(request==null) throw new IllegalArgumentException("Request required");
            if(request.clientDraftId()!=null) {
                var previous=db.queryForList("select id,import_payload::text as payload from factory_dispatches where shop_id=? and client_draft_id=?",p.shopId(),request.clientDraftId());
                if(!previous.isEmpty()) {
                    var r=previous.getFirst();check(!tree((String)r.get("payload")).equals(tree(encode(request))),"CLIENT_DRAFT_CONFLICT",Map.of("dispatchId",r.get("id")));
                    return response(p.shopId(),dispatch(p.shopId(),(UUID)r.get("id"),false));
                }
            }
            var order=order(p.shopId(),request.orderId(),true);var lines=validate(p.shopId(),order,request);
            var snapshot=(ObjectNode)tree((String)order.get("body"));snapshot.remove("lines");snapshot.put("id",request.orderId().toString());snapshot.put("orderNumber",(String)order.get("order_number"));
            UUID id=UUID.randomUUID();
            db.update("insert into factory_dispatches(id,shop_id,order_id,order_version,fulfillment_revision,dispatch_date,responsible_name,phone,vehicle,note,order_snapshot,client_draft_id,import_payload,created_by,updated_by) values(?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?::jsonb,?,?)",
                    id,p.shopId(),request.orderId(),request.orderVersion(),request.fulfillmentRevision(),request.dispatchDate(),request.responsibleName().strip(),text(request.phone(),50,false),text(request.vehicle(),100,false),text(request.note(),2000,false),encode(snapshot),request.clientDraftId(),encode(request),p.accountId(),p.accountId());
            lines(p.shopId(),id,request.orderId(),lines);return response(p.shopId(),dispatch(p.shopId(),id,false));
        });
    }
    static void draft(Map<String,Object> row,Long version) {
        sameVersion(version,((Number)row.get("version")).longValue(),"STALE_VERSION");
        check(!"DRAFT".equals(row.get("status")),"INVALID_STATUS",Map.of("status",row.get("status")));
    }
    public JsonNode update(Authentication auth,UUID id,Save request) {
        var p=owner(auth);lock(p.shopId());var row=dispatch(p.shopId(),id,true);
        if(request==null) throw new IllegalArgumentException("Request required");draft(row,request.version());
        UUID orderId=(UUID)row.get("order_id");check(!orderId.equals(request.orderId()),"IMMUTABLE_ORDER_REFERENCE",Map.of());
        check(request.clientDraftId()!=null&&!request.clientDraftId().equals(row.get("client_draft_id")),"IMMUTABLE_CLIENT_DRAFT",Map.of());
        var lines=validate(p.shopId(),order(p.shopId(),orderId,true),request);
        db.update("delete from factory_dispatch_lines where shop_id=? and dispatch_id=?",p.shopId(),id);
        lines(p.shopId(),id,orderId,lines);
        db.update("update factory_dispatches set fulfillment_revision=?,dispatch_date=?,responsible_name=?,phone=?,vehicle=?,note=?,version=version+1,updated_by=?,updated_at=now() where shop_id=? and id=?",
                request.fulfillmentRevision(),request.dispatchDate(),request.responsibleName().strip(),text(request.phone(),50,false),text(request.vehicle(),100,false),text(request.note(),2000,false),p.accountId(),p.shopId(),id);
        return response(p.shopId(),dispatch(p.shopId(),id,false));
    }
    public JsonNode transition(Authentication auth,UUID id,String operation,String key,Version request) {
        var p=owner(auth);return retry(p.shopId(),operation+":"+id,key,request,()->{
            if(request==null) throw new IllegalArgumentException("Version required");
            var row=dispatch(p.shopId(),id,true);draft(row,request.version());
            if(operation.equals("cancel")) {
                db.update("update factory_dispatches set status='CANCELLED',version=version+1,updated_by=?,updated_at=now() where shop_id=? and id=?",p.accountId(),p.shopId(),id);
            } else if(operation.equals("confirm")) {
                UUID orderId=(UUID)row.get("order_id");var order=order(p.shopId(),orderId,true);confirmedOrder(order);
                sameVersion(request.orderVersion(),((Number)order.get("version")).longValue(),"STALE_ORDER_VERSION");
                sameVersion(request.fulfillmentRevision(),revision(p.shopId(),orderId),"STALE_FULFILLMENT_REVISION");
                sameVersion(request.fulfillmentRevision(),((Number)row.get("fulfillment_revision")).longValue(),"DRAFT_FULFILLMENT_STALE");
                var progress=new HashMap<String,JsonNode>();source(p.shopId(),order).path("lines").forEach(l->progress.put(l.path("orderLineReference").asText(),l));
                var lines=db.queryForList("select *,snapshot::text as body from factory_dispatch_lines where shop_id=? and dispatch_id=? order by item_id,source_version,warehouse_id,location_id,batch",p.shopId(),id);
                for(var line:lines) {
                    var snapshot=tree((String)line.get("body"));var qty=(BigDecimal)line.get("quantity");String ref=key(snapshot);
                    var args=new Object[]{p.shopId(),line.get("item_id"),line.get("source_version"),line.get("warehouse_id"),line.get("location_id"),line.get("batch")};
                    var balances=db.queryForList("select quantity,reserved_quantity from factory_finished_balances where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=? for update",args);
                    check(balances.isEmpty(),"STOCK_UNAVAILABLE",Map.of("stockReference",ref));
                    validateRemaining(progress.get(ref),qty);
                    check(((BigDecimal)balances.getFirst().get("quantity")).compareTo(qty)<0,"STOCK_SHORTAGE",Map.of("stockReference",ref));
                    check(((BigDecimal)balances.getFirst().get("reserved_quantity")).compareTo(qty)<0,"RESERVATION_SHORTAGE",Map.of("stockReference",ref));
                    var places=db.queryForList("select l.id from factory_locations l join factory_warehouses w on w.shop_id=l.shop_id and w.id=l.warehouse_id where l.shop_id=? and l.warehouse_id=? and l.id=? and l.active and w.active for share of l,w",p.shopId(),line.get("warehouse_id"),line.get("location_id"));
                    check(places.isEmpty(),"INACTIVE_LOCATION",Map.of("stockReference",ref));
                    var productions=db.queryForList("select id from factory_productions where shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and normalized_batch=? and status='CONFIRMED' order by id limit 1",args);
                    check(productions.isEmpty(),"STOCK_ORIGIN_UNAVAILABLE",Map.of("stockReference",ref));
                    db.update("insert into factory_dispatch_movements(shop_id,dispatch_id,order_id,item_id,source_version,warehouse_id,location_id,batch,production_id,quantity,created_by) values(?,?,?,?,?,?,?,?,?,?,?)",
                            p.shopId(),id,orderId,line.get("item_id"),line.get("source_version"),line.get("warehouse_id"),line.get("location_id"),line.get("batch"),productions.getFirst().get("id"),qty,p.accountId());
                }
                db.update("update factory_dispatches set status='CONFIRMED',confirmed_at=now(),confirmed_by=?,version=version+1,updated_by=?,updated_at=now() where shop_id=? and id=?",p.accountId(),p.accountId(),p.shopId(),id);
            } else throw new IllegalArgumentException("Unsupported transition");
            return response(p.shopId(),dispatch(p.shopId(),id,false));
        });
    }
    public Object list(Authentication auth,Filters f,boolean sources) {
        long shop=owner(auth).shopId();
        if(f.page()<0||f.size()<1||f.size()>100||f.from()!=null&&f.to()!=null&&f.from().isAfter(f.to())) throw new IllegalArgumentException("Invalid pagination/date range");
        if(f.from()!=null) date(f.from());if(f.to()!=null) date(f.to());text(f.search(),200,false);text(f.barcode(),100,false);
        if(f.status()!=null&&(sources||!Set.of("DRAFT","CONFIRMED","CANCELLED").contains(f.status()))) throw new IllegalArgumentException("Invalid Dispatch status");
        String table=sources?"factory_orders o":"factory_dispatches o";
        String snapshot=sources?"o.document":"o.order_snapshot";
        String where=" where o.shop_id=?"+(sources?" and o.status='CONFIRMED'":"");
        List<Object> args=new ArrayList<>();args.add(shop);
        if(f.orderId()!=null){where+=" and "+(sources?"o.id":"o.order_id")+"=?";args.add(f.orderId());}
        if(f.buyerId()!=null){where+=" and "+snapshot+"->>'buyerId'=?";args.add(f.buyerId().toString());}
        if(f.status()!=null){where+=" and o.status=?";args.add(f.status());}
        String date=sources?"("+snapshot+"->>'deliveryDate')::date":"o.dispatch_date";
        if(f.from()!=null){where+=" and "+date+">=?";args.add(f.from());}if(f.to()!=null){where+=" and "+date+"<=?";args.add(f.to());}
        if(f.search()!=null&&!f.search().isBlank()) {
            where+=" and strpos(lower(concat_ws(' ',"+(sources?"o.order_number": "o.dispatch_number,"+snapshot+"->>'orderNumber'")+","+snapshot+"->'customer'->>'name',"+snapshot+"->'customer'->>'code',"+snapshot+"->>'phone')),lower(?))>0";args.add(f.search());
        }
        if(f.barcode()!=null&&!f.barcode().isBlank()) {
            where+=sources?" and exists(select 1 from jsonb_array_elements(o.document->'lines') l where l->>'barcode'=?)":" and exists(select 1 from factory_dispatch_lines l where l.shop_id=o.shop_id and l.dispatch_id=o.id and l.snapshot->>'barcode'=?)";
            args.add(f.barcode().strip().toUpperCase(Locale.ROOT));
        }
        long total=db.queryForObject("select count(*) from "+table+where,Long.class,args.toArray());args.add(f.size());args.add((long)f.page()*f.size());
        var ids=db.query("select o.id from "+table+where+" order by "+date+" desc,o.id limit ? offset ?",(r,n)->r.getObject(1,UUID.class),args.toArray());
        List<JsonNode> content=new ArrayList<>();
        for(UUID id:ids) {
            if(sources){var o=order(shop,id,false);if("CONFIRMED".equals(o.get("status"))) content.add(source(shop,o));}
            else content.add(response(shop,dispatch(shop,id,false)));
        }
        return Map.of("content",content,"page",f.page(),"size",f.size(),"totalElements",total);
    }
}
