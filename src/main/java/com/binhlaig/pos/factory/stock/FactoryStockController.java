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
    public record Mapping(long receivingId, BigDecimal stockUnitsPerSale, String posUnit) {}

    @PostMapping("/mappings/{productId}") @PreAuthorize("hasRole('ADMIN')") @Transactional
    public Map<String,Object> map(Authentication auth,@PathVariable long productId,@RequestBody Mapping m) {
        long shop=AccountPrincipal.require(auth).shopId();
        db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop);
        if(m.stockUnitsPerSale()==null || m.stockUnitsPerSale().signum()<=0 || m.stockUnitsPerSale().scale()>12 || m.posUnit()==null || m.posUnit().isBlank() || m.posUnit().length()>200)
            throw new IllegalArgumentException("Positive conversion and POS unit required");
        int inserted=db.update("insert into factory_pos_mappings(shop_id,product_id,receiving_id,stock_units_per_sale,pos_unit) select ?,p.id,r.id,?,? from products p join factory_receivings r on r.shop_id=p.shop_id where p.shop_id=? and p.id=? and r.id=? and r.status='CONFIRMED' on conflict do nothing",shop,m.stockUnitsPerSale(),m.posUnit(),shop,productId,m.receivingId());
        if(inserted!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Same-shop product and confirmed Receiving required; mapping may already exist");
        return Map.of("productId",productId,"receivingId",m.receivingId(),"stockUnitsPerSale",m.stockUnitsPerSale(),"posUnit",m.posUnit());
    }

    @GetMapping({"/balances","/history"})
    public Map<String,Object> stock(Authentication auth,jakarta.servlet.http.HttpServletRequest request,
            @RequestParam(required=false) Long warehouseId,@RequestParam(required=false) Long locationId,
            @RequestParam(required=false) String batch,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        long shop=AccountPrincipal.require(auth).shopId();
        if(page<0 || size<1 || size>100 || search.length()>200) throw new IllegalArgumentException("Invalid pagination/search");
        boolean history=request.getRequestURI().endsWith("/history");
        String source=history ? "(select shop_id,receiving_id,quantity as quantity_delta,'STOCK_IN' as type,created_at,id::text as movement_id from factory_finished_movements union all select shop_id,receiving_id,-quantity,'SALE_OUT',created_at,'sale-'||id from factory_sale_movements) x join factory_receivings r on r.shop_id=x.shop_id and r.id=x.receiving_id" : "factory_finished_balances x join factory_receivings r on r.shop_id=x.shop_id and r.item_id=x.item_id and r.source_version=x.source_version and r.warehouse_id=x.warehouse_id and r.location_id=x.location_id and r.normalized_batch=x.batch and r.status='CONFIRMED'";
        String where=" where r.shop_id=?";
        List<Object> args=new ArrayList<>(List.of(shop));
        if(warehouseId!=null){where+=" and r.warehouse_id=?";args.add(warehouseId);}
        if(locationId!=null){where+=" and r.location_id=?";args.add(locationId);}
        if(batch!=null){where+=" and r.normalized_batch=upper(trim(?))";args.add(batch);}
        where+=" and (strpos(lower(r.snapshot->>'productName'),lower(?))>0 or strpos(lower(r.barcode),lower(?))>0 or exists(select 1 from factory_pos_mappings m join products p on p.id=m.product_id and p.shop_id=m.shop_id where m.shop_id=r.shop_id and m.receiving_id=r.id and (strpos(lower(p.product_name),lower(?))>0 or strpos(lower(p.barcode),lower(?))>0)))";
        args.addAll(List.of(search,search,search,search));
        long total=db.queryForObject("select count(*) from "+source+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var content=db.queryForList("select x.*,r.barcode,r.snapshot->>'productName' as product_name,r.warehouse_id,r.location_id,r.normalized_batch,r.sale_unit from "+source+where+(history?" order by x.created_at desc,x.movement_id":" order by r.id")+" limit ? offset ?",args.toArray());
        return Map.of("content",content,"page",page,"size",size,"totalElements",total);
    }

    @GetMapping(value="/events",produces="text/event-stream")
    public SseEmitter events(Authentication auth) {
        var p=AccountPrincipal.require(auth);
        SseEmitter emitter=new SseEmitter(30000L);
        // Short streams force regular JWT/session reauthentication. No token in the URL.
        Thread.startVirtualThread(()->{
            try {
                long cursor=0;
                emitter.send(SseEmitter.event().name("refresh").data("{\"fullRefresh\":true}"));
                for(int n=0;n<25;n++) {
                    var session=sessions.find(p.sessionId());
                    if(session.isEmpty() || !session.get().active() || !session.get().shopId().equals(p.shopId())) break;
                    Long latest=db.queryForObject("select coalesce(max(id),0) from factory_stock_events where shop_id=?",Long.class,p.shopId());
                    if(latest>cursor){cursor=latest;emitter.send(SseEmitter.event().id(Long.toString(cursor)).name("stock-change").data("{\"refetch\":true}"));}
                    else emitter.send(SseEmitter.event().comment("heartbeat"));
                    Thread.sleep(1000);
                }
                emitter.complete();
            } catch(Exception e){emitter.completeWithError(e);}
        });
        return emitter;
    }
}
