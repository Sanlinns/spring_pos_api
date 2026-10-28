package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;

/** Visibility markers only: never modifies stock or its source documents. */
@RestController
@RequestMapping("/api/factory/warehouse/archives")
@RequiredArgsConstructor
@Transactional
public class FactoryWarehouseArchiveController {
    private final JdbcTemplate db;
    private final UserRepository users;
    private final ShopRepository shops;

    public record Key(String stockKind, Long itemId, Long sourceVersion, Long warehouseId, Long locationId, String batch) {}
    public record ArchiveRequest(Key key, String name, String reason) {}
    public record ArchivedRow(Key key, String name, String reason, @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Instant archivedAt) {}

    private long owner(Authentication auth) {
        var p=AccountPrincipal.require(auth);
        if(p.requireUser(users).getRole()!=Role.ADMIN
                || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))
                || !"FACTORY".equals(shops.findById(p.shopId()).orElseThrow(()->
                    new ResponseStatusException(HttpStatus.FORBIDDEN,"Shop unavailable")).getBusinessType()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Factory owner required");
        return p.shopId();
    }
    private Key key(Key k) {
        if(k==null || k.stockKind()==null || !Set.of("BULK","FINISHED").contains(k.stockKind())
                || k.itemId()==null || k.itemId()<=0 || k.sourceVersion()==null || k.sourceVersion()<0
                || k.warehouseId()==null || k.warehouseId()<=0 || k.locationId()==null || k.locationId()<=0
                || k.batch()==null || k.batch().isBlank() || k.batch().length()>100)
            throw new IllegalArgumentException("Stock kind, positive item/warehouse/location IDs, nonnegative sourceVersion and batch (1..100 characters) required");
        // Use precisely the database's identity normalization, including database collation.
        String batch=db.queryForObject("select upper(trim(?))",String.class,k.batch());
        return new Key(k.stockKind(),k.itemId(),k.sourceVersion(),k.warehouseId(),k.locationId(),batch);
    }
    private Object[] args(long shop,Key k) {
        return new Object[]{shop,k.stockKind(),k.itemId(),k.sourceVersion(),k.warehouseId(),k.locationId(),k.batch()};
    }
    private static final String IDENTITY="shop_id=? and stock_kind=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and batch=?";
    private ArchivedRow row(java.sql.ResultSet r,int index) throws java.sql.SQLException {
        return new ArchivedRow(new Key(r.getString("stock_kind"),r.getLong("item_id"),r.getLong("source_version"),r.getLong("warehouse_id"),r.getLong("location_id"),r.getString("batch")),r.getString("name"),r.getString("reason"),r.getTimestamp("archived_at").toInstant());
    }
    private void lock(long shop) { db.queryForObject("select pg_advisory_xact_lock(?)",Object.class,shop); }
    // This controller's SQL failures must not reach the legacy generic exception handler,
    // which includes exception messages in public responses.
    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Map<String,String> databaseFailure(DataAccessException ignored) {
        return Map.of("message","Warehouse archive could not be processed; retry later");
    }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String,String> invalidJson(Exception ignored) {
        return Map.of("message","Invalid archive JSON request");
    }
    @GetMapping
    @Transactional(readOnly=true)
    public List<ArchivedRow> list(Authentication auth) {
        return db.query("select * from factory_warehouse_archives where shop_id=? order by archived_at desc,stock_kind,item_id,source_version,warehouse_id,location_id,batch",this::row,owner(auth));
    }
    @PostMapping
    public ArchivedRow archive(Authentication auth,@RequestBody ArchiveRequest request) {
        long shop=owner(auth);
        if(request==null || request.name()==null || request.name().isBlank() || request.name().length()>200
                || request.reason()==null || request.reason().isBlank() || request.reason().length()>1000)
            throw new IllegalArgumentException("Name (1..200 characters) and a nonblank reason (1..1000 characters) required");
        Key k=key(request.key());lock(shop);
        String source=k.stockKind().equals("BULK")
                ? "factory_receivings where stock_kind='BULK' and " : "factory_finished_sources where ";
        boolean exists=Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from "+source+
                "shop_id=? and item_id=? and source_version=? and warehouse_id=? and location_id=? and normalized_batch=? and status='CONFIRMED')",
                Boolean.class,shop,k.itemId(),k.sourceVersion(),k.warehouseId(),k.locationId(),k.batch()));
        if(!exists) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Confirmed Warehouse stock row not found");
        db.update("insert into factory_warehouse_archives(shop_id,stock_kind,item_id,source_version,warehouse_id,location_id,batch,name,reason) values(?,?,?,?,?,?,?,?,?) on conflict(shop_id,stock_kind,item_id,source_version,warehouse_id,location_id,batch) do nothing",
                shop,k.stockKind(),k.itemId(),k.sourceVersion(),k.warehouseId(),k.locationId(),k.batch(),request.name().strip(),request.reason().strip());
        return db.query("select * from factory_warehouse_archives where "+IDENTITY,this::row,args(shop,k)).getFirst();
    }
    @DeleteMapping
    public Map<String,Boolean> restore(Authentication auth,@RequestBody Key request) {
        long shop=owner(auth);Key k=key(request);lock(shop);
        // Restoration deliberately requires no live balance or source lookup.
        db.update("delete from factory_warehouse_archives where "+IDENTITY,args(shop,k));
        return Map.of("archived",false);
    }
}


