package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.auth.session.SessionStore;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.*;

@RestController @RequiredArgsConstructor @RequestMapping("/api/factory/stock")
public class FactoryStockController {
    private final JdbcTemplate db;
    private final SessionStore sessions;
    public record Mapping(Long receivingId, BigDecimal stockUnitsPerSale, String posUnit, String inventoryScope, Long productionId) {
        public Mapping(long receivingId,BigDecimal stockUnitsPerSale,String posUnit){this(receivingId,stockUnitsPerSale,posUnit,null,null);}
        public Mapping(long receivingId,BigDecimal stockUnitsPerSale,String posUnit,String scope){this(receivingId,stockUnitsPerSale,posUnit,scope,null);}
    }
    private AccountPrincipal factory(Authentication auth) {
        var p=AccountPrincipal.require(auth);
        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,p.shopId())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory shop required");
        return p;
    }

    @GetMapping("/capabilities")
    public Map<String,Object> capabilities(Authentication auth) {
        factory(auth);
        return Map.of("inventoryScopes",List.of("WAREHOUSE"),"movementTypes",List.of("STOCK_IN","PRODUCTION_IN","SALE_OUT","DISPATCH_OUT"),
                "unavailableFlows",List.of("SHOP_TRANSFER","CONSIGNMENT","FACTORY_RETURN","FACTORY_ADJUSTMENT"));
    }

    @PostMapping("/mappings/{productId}") @PreAuthorize("hasRole('ADMIN')") @Transactional
    public Map<String,Object> map(Authentication auth,@PathVariable long productId,@RequestBody Mapping m) {
        var principal=factory(auth);long shop=principal.shopId();
        if(principal.accountType()!=AccountPrincipal.AccountType.USER || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory owner required");
        if(m.inventoryScope()!=null && !"WAREHOUSE".equals(m.inventoryScope()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Shop/consignee inventory is not implemented; warehouse fallback is forbidden");
        db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop);
        if((m.receivingId()==null)==(m.productionId()==null) || m.receivingId()!=null && m.receivingId()<=0 || m.productionId()!=null && m.productionId()<=0 || productId<=0 || m.stockUnitsPerSale()==null || m.stockUnitsPerSale().signum()<=0 || m.stockUnitsPerSale().compareTo(BigDecimal.TEN.pow(30))>=0 || m.stockUnitsPerSale().scale()>12 || m.posUnit()==null || m.posUnit().isBlank() || m.posUnit().length()>200)
            throw new IllegalArgumentException("Positive conversion and POS unit required");
        String origin=m.productionId()!=null?"production_id":"receiving_id";
        Object originId=m.productionId()!=null?m.productionId():m.receivingId();
        int inserted=db.update("insert into factory_pos_mappings(shop_id,product_id,"+origin+",stock_units_per_sale,pos_unit) select ?,p.id,r.id,?,? from products p join factory_finished_sources r on r.shop_id=p.shop_id join factory_warehouses w on w.shop_id=r.shop_id and w.id=r.warehouse_id join factory_locations l on l.shop_id=r.shop_id and l.warehouse_id=r.warehouse_id and l.id=r.location_id where p.shop_id=? and p.id=? and r.id=? and r."+origin+" is not null and r.status='CONFIRMED' and p.deleted_at is null and w.active and l.active on conflict do nothing",shop,m.stockUnitsPerSale(),m.posUnit(),shop,productId,originId);
        if(inserted!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Same-shop product and confirmed Receiving at an active warehouse/location required; mapping may already exist");
        return Map.of("productId",productId,m.productionId()!=null?"productionId":"receivingId",originId,"stockUnitsPerSale",m.stockUnitsPerSale(),"posUnit",m.posUnit(),"inventoryScope","WAREHOUSE");
    }

    @GetMapping("/mappings")
    public Map<String,Object> mappings(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        long shop=factory(auth).shopId();if(page<0 || size<1 || size>100)throw new IllegalArgumentException("Invalid pagination");
        long total=db.queryForObject("select count(*) from factory_pos_mappings where shop_id=?",Long.class,shop);
        var rows=db.queryForList("select m.*,p.product_name,p.barcode,r.warehouse_id,r.location_id,r.normalized_batch,r.sale_unit,coalesce(b.quantity-b.reserved_quantity,0)::text as stock_quantity,(w.active and l.active and p.deleted_at is null and p.available_for_sale) as sale_enabled from factory_pos_mappings m join products p on p.id=m.product_id and p.shop_id=m.shop_id join factory_finished_sources r on r.shop_id=m.shop_id and (r.receiving_id=m.receiving_id or r.production_id=m.production_id) join factory_warehouses w on w.shop_id=r.shop_id and w.id=r.warehouse_id join factory_locations l on l.shop_id=r.shop_id and l.warehouse_id=r.warehouse_id and l.id=r.location_id left join factory_finished_balances b on b.shop_id=r.shop_id and b.item_id=r.item_id and b.source_version=r.source_version and b.warehouse_id=r.warehouse_id and b.location_id=r.location_id and b.batch=r.normalized_batch where m.shop_id=? order by m.product_id limit ? offset ?",shop,size,(long)page*size);
        for(var row:rows) {
            var rate=((BigDecimal)row.get("stock_units_per_sale")).stripTrailingZeros();
            int scale=Math.max(0,rate.scale());var denominator=java.math.BigInteger.TEN.pow(scale);
            var numerator=rate.movePointRight(scale).toBigIntegerExact();
            var step=denominator.divide(denominator.gcd(numerator));
            var maximum=Boolean.TRUE.equals(row.get("sale_enabled"))
                    ? new BigDecimal((String)row.get("stock_quantity")).divideToIntegralValue(rate).toBigInteger()
                    : java.math.BigInteger.ZERO;
            row.put("conversion",rate.toPlainString());row.put("pos_quantity_step",step.toString());
            row.put("available_pos_quantity",maximum.divide(step).multiply(step).toString());
        }
        return Map.of("content",rows,"page",page,"size",size,"totalElements",total);
    }

    @GetMapping({"/balances","/history"})
    public Map<String,Object> stock(Authentication auth,jakarta.servlet.http.HttpServletRequest request,
                                    @RequestParam(required=false) Long warehouseId,@RequestParam(required=false) Long locationId,
                                    @RequestParam(required=false) String batch,@RequestParam(defaultValue="") String search,
                                    @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,
                                    @RequestParam(required=false) String type) {
        long shop=factory(auth).shopId();
        if(page<0 || size<1 || size>100 || search.length()>200) throw new IllegalArgumentException("Invalid pagination/search");
        boolean history=request.getRequestURI().endsWith("/history");
        if(type!=null && (!history || !Set.of("STOCK_IN","PRODUCTION_IN","SALE_OUT","DISPATCH_OUT","TRANSFER","RETURN","ADJUSTMENT").contains(type)))
            throw new IllegalArgumentException("Valid movement type applies to history only");
        // One balance per stock key even when several Receivings share that key.
        String stockKey=" rr.shop_id=x.shop_id and rr.sheet_id=x.sheet_id and rr.item_id=x.item_id and rr.source_version=x.source_version and rr.warehouse_id=x.warehouse_id and rr.location_id=x.location_id and rr.normalized_batch=x.batch";
        String source=history
                ? "factory_finished_ledger x join factory_finished_sources r on r.shop_id=x.shop_id and (r.receiving_id=x.receiving_id or r.production_id=x.production_id)"
                : "factory_finished_balances x join lateral (select rr.* from factory_finished_sources rr where "+stockKey+" and rr.status='CONFIRMED' order by rr.id limit 1) r on true";
        String where=" where r.shop_id=?";
        List<Object> args=new ArrayList<>(List.of(shop));
        if(warehouseId!=null){where+=" and r.warehouse_id=?";args.add(warehouseId);}
        if(locationId!=null){where+=" and r.location_id=?";args.add(locationId);}
        if(batch!=null){where+=" and r.normalized_batch=upper(trim(?))";args.add(batch);}
        if(type!=null){where+=" and x.type=?";args.add(type);}
        where+=" and (strpos(lower(r.snapshot->>'productName'),lower(?))>0 or strpos(lower(r.barcode),lower(?))>0 or exists(select 1 from factory_pos_mappings m join products p on p.id=m.product_id and p.shop_id=m.shop_id join factory_finished_sources mr on mr.shop_id=m.shop_id and (mr.receiving_id=m.receiving_id or mr.production_id=m.production_id) where mr.shop_id=r.shop_id and mr.item_id=r.item_id and mr.source_version=r.source_version and mr.warehouse_id=r.warehouse_id and mr.location_id=r.location_id and mr.normalized_batch=r.normalized_batch and (strpos(lower(p.product_name),lower(?))>0 or strpos(lower(p.barcode),lower(?))>0)))";
        args.addAll(List.of(search,search,search,search));
        long total=db.queryForObject("select count(*) from "+source+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        // Immutable movement history supplies original receipts and cumulative sales.
        // Do not change balances or subtract sales again here. All columns are read
        // in one SQL statement so concurrent checkout cannot mix old/new totals.
        String totals=history ? "" :
                ", (select coalesce(sum(m.quantity),0)::text from factory_finished_movements m join factory_finished_sources rr on rr.shop_id=m.shop_id and rr.receiving_id=m.receiving_id where "+stockKey+") as received_quantity"+
                ", (select coalesce(sum(m.quantity),0)::text from factory_sale_movements m join factory_finished_sources rr on rr.shop_id=m.shop_id and (rr.receiving_id=m.receiving_id or rr.production_id=m.production_id) where "+stockKey+") as sold_quantity"+
                ", (select coalesce(sum(m.quantity),0)::text from factory_production_outputs m join factory_finished_sources rr on rr.shop_id=m.shop_id and rr.production_id=m.production_id where "+stockKey+") as produced_quantity"+
                ", (select coalesce(sum(m.quantity),0)::text from factory_dispatch_movements m join factory_dispatches d on d.shop_id=m.shop_id and d.id=m.dispatch_id and d.status='CONFIRMED' where m.shop_id=x.shop_id and m.item_id=x.item_id and m.source_version=x.source_version and m.warehouse_id=x.warehouse_id and m.location_id=x.location_id and m.batch=x.batch) as dispatched_quantity"+
                ", x.quantity::text as remaining_quantity, x.reserved_quantity::text as reserved_quantity, (x.quantity-x.reserved_quantity)::text as available_quantity";
        var content=db.queryForList("select x.*,r.receiving_id,r.production_id,r.origin,r.barcode,r.snapshot->>'productName' as product_name,r.warehouse_id,r.location_id,r.normalized_batch,r.sale_unit,'WAREHOUSE' as inventory_scope"+totals+" from "+source+where+(history?" order by x.created_at desc,x.movement_id":" order by r.origin,r.id")+" limit ? offset ?",args.toArray());
        return Map.of("content",content,"page",page,"size",size,"totalElements",total);
    }

    @GetMapping(value="/events",produces="text/event-stream")
    public SseEmitter events(Authentication auth) {
        return new FactoryStockEvents(db,sessions).open(factory(auth));
    }
}
