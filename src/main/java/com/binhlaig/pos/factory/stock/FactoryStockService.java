package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.modules.product.Product;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.math.BigDecimal;

@Service @RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class FactoryStockService {
    private final JdbcTemplate db;

    /** Finance closes use their stored timezone; never reinterpret an already closed date. */
    public void assertReceiptVoidAllowed(com.binhlaig.pos.receipt.entity.PosReceipt receipt) {
        boolean closed = Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from factory_finance_closes c where c.shop_id=?
                  and c.period_type='DAY' and c.period_start =
                  case when cast(? as timestamptz) is not null
                    then (cast(? as timestamptz) at time zone c.timezone)::date
                    else cast(? as timestamp)::date end)
                """, Boolean.class, receipt.getShopId(), receipt.getCreatedAtUtc() == null ? null : receipt.getCreatedAtUtc().toString(),
                receipt.getCreatedAtUtc() == null ? null : receipt.getCreatedAtUtc().toString(), receipt.getCreatedAt()));
        if (closed) throw new com.binhlaig.pos.receipt.service.ReceiptVoidException(HttpStatus.CONFLICT,
                "ACCOUNTING_PERIOD_CLOSED", "Receipt date belongs to a closed accounting period");
        if (Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",
                Boolean.class, receipt.getShopId())))
            throw new com.binhlaig.pos.receipt.service.ReceiptVoidException(HttpStatus.CONFLICT,
                    "FACTORY_REVERSAL_NOT_SUPPORTED", "Factory receipts require warehouse reconciliation");
    }

    public boolean hasFactorySaleHistory(Product product) {
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_sale_movements where shop_id=? and product_id=?)",
                Boolean.class, product.getShopId(), product.getId()));
    }

    public boolean mapped(Product product) {
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_pos_mappings where shop_id=? and product_id=?)", Boolean.class, product.getShopId(), product.getId()));
    }

    /** Products have already been locked by ID under the shop/request lock. Lock every factory
     * stock key before processing receipt lines so reversed carts acquire identical batch order. */
    public void lockForProducts(long shop, java.util.Collection<Long> productIds) {
        var ids=productIds.stream().distinct().sorted().toList();
        if(ids.isEmpty())return;
        var args=new java.util.ArrayList<Object>();args.add(shop);args.addAll(ids);
        String placeholders=String.join(",",java.util.Collections.nCopies(ids.size(),"?"));
        db.queryForList("select b.item_id from factory_finished_balances b join factory_finished_sources r on r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.normalized_batch=b.batch join factory_pos_mappings m on m.shop_id=r.shop_id and (m.receiving_id=r.receiving_id or m.production_id=r.production_id) where b.shop_id=? and m.product_id in ("+placeholders+") and r.status='CONFIRMED' order by b.item_id,b.source_version,b.warehouse_id,b.location_id,b.batch for update of b",args.toArray());
    }

    public boolean sell(Product product, BigDecimal sold, String reference) {
        if(sold==null || sold.signum()<=0 || reference==null || reference.isBlank() || reference.length()>200)
            throw new IllegalArgumentException("Positive sale quantity and reference required");
        var mappings=db.queryForList("select * from factory_pos_mappings where shop_id=? and product_id=?",product.getShopId(),product.getId());
        if(mappings.isEmpty()) {
            if(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,product.getShopId())))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Factory product requires an explicit inventory mapping");
            return false;
        }
        var m=mappings.getFirst();
        if(m.get("inventory_scope")!=null && !"WAREHOUSE".equals(m.get("inventory_scope")))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Shop/consignee inventory is not implemented; warehouse fallback is forbidden");
        BigDecimal quantity=sold.multiply((BigDecimal)m.get("stock_units_per_sale"));
        if(quantity.signum()<=0 || quantity.stripTrailingZeros().scale()>0 || quantity.compareTo(BigDecimal.TEN.pow(30))>=0)
            throw new IllegalArgumentException("Sale must convert to a positive whole stock quantity");
        boolean production=m.get("production_id")!=null;
        String originColumn=production?"production_id":"receiving_id";
        Object originId=m.get(originColumn);
        var rows=db.queryForList("select b.quantity-b.reserved_quantity as quantity from factory_finished_balances b join factory_finished_sources r on r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.normalized_batch=b.batch join factory_warehouses w on w.shop_id=r.shop_id and w.id=r.warehouse_id join factory_locations l on l.shop_id=r.shop_id and l.warehouse_id=r.warehouse_id and l.id=r.location_id where r.shop_id=? and r."+originColumn+"=? and r.status='CONFIRMED' and w.active and l.active for update of b",product.getShopId(),originId);
        if(rows.isEmpty() || ((BigDecimal)rows.getFirst().get("quantity")).compareTo(quantity)<0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Insufficient Factory stock");
        db.update("update factory_finished_balances b set quantity=b.quantity-? from factory_finished_sources r where r.shop_id=? and r."+originColumn+"=? and r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.normalized_batch=b.batch",quantity,product.getShopId(),originId);
        db.update("insert into factory_sale_movements(shop_id,product_id,"+originColumn+",quantity,reference) values(?,?,?,?,?)",product.getShopId(),product.getId(),originId,quantity,reference);
        return true;
    }
}
