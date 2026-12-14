package com.binhlaig.pos.modules.supplier;

import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.modules.product.StockRequestService;
import com.binhlaig.pos.modules.purchase.*;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor @Transactional
public class SupplierService {
    public enum Status { ACTIVE, INACTIVE }
    public record Create(@NotBlank @Size(max=64) String supplierCode, @NotBlank @Size(max=255) String name,
                         @Size(max=255) String contactName, @Size(max=64) String phone,
                         @Email @Size(max=255) String email, @Size(max=1000) String address,
                         @Size(max=2000) String note, @NotNull Status status) {
        public Create { status=status==null ? Status.ACTIVE : status; }
    }
    public record Save(@NotBlank @Size(max=64) String supplierCode, @NotBlank @Size(max=255) String name,
                       @Size(max=255) String contactName, @Size(max=64) String phone,
                       @Email @Size(max=255) String email, @Size(max=1000) String address,
                       @Size(max=2000) String note, @NotNull Status status) {}
    private final JdbcTemplate db;
    private final PurchaseStore store;
    private final AccountContextService accounts;
    private final StockRequestService requests;
    public JsonNode create(Authentication auth,Create r) {
        return save(auth,null,new Save(r.supplierCode(),r.name(),r.contactName(),r.phone(),r.email(),r.address(),r.note(),r.status()));
    }
    public JsonNode get(Authentication auth,long id) { return get(accounts.requireOwner(auth).getShopId(),id); }
    public JsonNode get(long shop,long id) {
        var rows=store.rows("select * from suppliers where shop_id=? and id=?",shop,id);
        if(rows.isEmpty()) throw new PurchaseException(HttpStatus.NOT_FOUND,"SUPPLIER_NOT_FOUND","Supplier not found in this shop");
        return rows.getFirst();
    }
    public Page<JsonNode> list(Authentication auth,String search,Status status,int page,int size) {
        long shop=accounts.requireOwner(auth).getShopId();
        if(page<0 || size<1 || size>100 || (long)page*size>Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid pagination");
        String term=search==null ? "" : search.trim();
        String filter=" where shop_id=? and (?='' or name ilike '%'||?||'%' or supplier_code ilike '%'||?||'%') and (?='' or status=?)";
        String s=status==null ? "" : status.name();
        long count=db.queryForObject("select count(*) from suppliers"+filter,Long.class,shop,term,term,term,s,s);
        return new PageImpl<>(store.rows("select * from suppliers"+filter+" order by id desc limit ? offset ?",shop,term,term,term,s,s,size,(long)page*size),PageRequest.of(page,size),count);
    }
    public JsonNode save(Authentication auth,Long id,Save r) {
        long shop=accounts.requireOwner(auth).getShopId(); requests.lockShop(shop);
        if(id!=null) get(shop,id);
        String code=r.supplierCode().trim().toUpperCase(java.util.Locale.ROOT);
        if(db.queryForObject("select count(*) from suppliers where shop_id=? and supplier_code=? and id<>?",Long.class,shop,code,id==null ? 0 : id)>0)
            throw PurchaseException.conflict("SUPPLIER_DUPLICATE_CODE","Supplier code already exists in this shop");
        if(id==null) id=db.queryForObject("""
            insert into suppliers(shop_id,supplier_code,name,contact_name,phone,email,address,note,status)
            values(?,?,?,?,?,?,?,?,?) returning id
            """,Long.class,shop,code,r.name().trim(),r.contactName(),r.phone(),r.email(),r.address(),r.note(),r.status().name());
        else db.update("update suppliers set supplier_code=?,name=?,contact_name=?,phone=?,email=?,address=?,note=?,status=?,updated_at=now() where shop_id=? and id=?",
                code,r.name().trim(),r.contactName(),r.phone(),r.email(),r.address(),r.note(),r.status().name(),shop,id);
        return get(shop,id);
    }
    public void deactivate(Authentication auth,long id) {
        long shop=accounts.requireOwner(auth).getShopId(); requests.lockShop(shop); get(shop,id);
        db.update("update suppliers set status='INACTIVE',updated_at=now() where shop_id=? and id=?",shop,id);
    }
}
