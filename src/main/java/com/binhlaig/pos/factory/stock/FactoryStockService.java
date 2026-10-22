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

    public boolean mapped(Product product) {
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from factory_pos_mappings where shop_id=? and product_id=?)", Boolean.class, product.getShopId(), product.getId()));
    }

    public boolean sell(Product product, BigDecimal sold, String reference) {
        var mappings=db.queryForList("select * from factory_pos_mappings where shop_id=? and product_id=?",product.getShopId(),product.getId());
        if(mappings.isEmpty()) {
            if(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from shops where id=? and business_type='FACTORY')",Boolean.class,product.getShopId())))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Factory product requires an explicit inventory mapping");
            return false;
        }
        var m=mappings.getFirst();
        BigDecimal quantity=sold.multiply((BigDecimal)m.get("stock_units_per_sale"));
        if(quantity.signum()<=0 || quantity.stripTrailingZeros().scale()>0 || quantity.precision()>30)
            throw new IllegalArgumentException("Sale must convert to a positive whole stock quantity");
        var rows=db.queryForList("select b.quantity from factory_finished_balances b join factory_receivings r on r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.normalized_batch=b.batch where r.shop_id=? and r.id=? and r.status='CONFIRMED' for update of b",product.getShopId(),m.get("receiving_id"));
        if(rows.isEmpty() || ((BigDecimal)rows.getFirst().get("quantity")).compareTo(quantity)<0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Insufficient Factory stock");
        db.update("update factory_finished_balances b set quantity=b.quantity-? from factory_receivings r where r.shop_id=? and r.id=? and r.shop_id=b.shop_id and r.item_id=b.item_id and r.source_version=b.source_version and r.warehouse_id=b.warehouse_id and r.location_id=b.location_id and r.normalized_batch=b.batch",quantity,product.getShopId(),m.get("receiving_id"));
        db.update("insert into factory_sale_movements(shop_id,product_id,receiving_id,quantity,reference) values(?,?,?,?,?)",product.getShopId(),product.getId(),m.get("receiving_id"),quantity,reference);
        return true;
    }
}
