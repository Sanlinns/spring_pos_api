package com.binhlaig.pos.market.catalog;

import com.binhlaig.pos.market.catalog.dto.*;
import com.binhlaig.pos.market.shop.MarketShopRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.*;
import java.sql.*;

@Repository @RequiredArgsConstructor
public class MarketCatalogRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public static final String SALEABLE="""
        p.deleted_at IS NULL AND p.available_for_sale=true AND p.product_quantity_amount>0
        AND p.product_price>0 AND p.unit IS NOT NULL AND btrim(p.unit)<>''
        AND btrim(p.product_name)<>''
        """;
    private static final String PUBLIC="""
        FROM products p JOIN market_publications pub ON pub.product_id=p.id AND pub.shop_id=p.shop_id
        JOIN market_shops m ON m.id=pub.market_shop_id AND m.shop_id=p.shop_id
        JOIN shops s ON s.id=m.shop_id LEFT JOIN shop_features f ON f.shop_id=s.id
        LEFT JOIN shop_settings ss ON ss.shop_id=s.id
        WHERE m.slug=:slug AND pub.published=true AND
        """+MarketShopRepository.ELIGIBLE+" AND "+SALEABLE;
    private static final String FILTER=" AND strpos(lower(p.product_name),lower(:q))>0 AND (:category='' OR p.category=:category)";
    private static final String FIELDS="p.id,p.product_name,p.product_price,p.unit,p.category,p.image_path,pub.published";
    private static MarketProductResponse map(ResultSet r,int i) throws SQLException {
        return new MarketProductResponse(r.getString("id"),r.getString("product_name"),r.getBigDecimal("product_price"),
            r.getString("unit"),r.getString("category"),r.getString("image_path"),r.getBoolean("published"));
    }
    public MarketPage<MarketProductResponse> products(String slug,String q,String category,int page,int size) {
        var args=new HashMap<String,Object>(Map.of("slug",slug,"q",q,"category",category,"size",size,"offset",(long)page*size));
        var rows=jdbc.query("SELECT "+FIELDS+" "+PUBLIC+FILTER+" ORDER BY p.id LIMIT :size OFFSET :offset",args,MarketCatalogRepository::map);
        long count=jdbc.queryForObject("SELECT count(*) "+PUBLIC+FILTER,args,Long.class);
        return MarketPage.of(rows,page,size,count);
    }
    public Optional<MarketProductResponse> product(String slug,long id) {
        return jdbc.query("SELECT "+FIELDS+" "+PUBLIC+" AND p.id=:id",Map.of("slug",slug,"id",id),MarketCatalogRepository::map).stream().findFirst();
    }
    public MarketPage<String> categories(String slug,int page,int size) {
        var args=Map.of("slug",slug,"size",size,"offset",(long)page*size);
        String where=PUBLIC+" AND p.category IS NOT NULL AND btrim(p.category)<>''";
        return MarketPage.of(jdbc.queryForList("SELECT DISTINCT p.category "+where+" ORDER BY p.category LIMIT :size OFFSET :offset",args,String.class),
            page,size,jdbc.queryForObject("SELECT count(DISTINCT p.category) "+where,args,Long.class));
    }
    public MarketPage<MarketProductResponse> merchantProducts(long shopId,long marketId,String q,int page,int size) {
        var args=Map.of("shop",shopId,"market",marketId,"q",q,"size",size,"offset",(long)page*size);
        String from=" FROM products p LEFT JOIN market_publications pub ON pub.product_id=p.id AND pub.market_shop_id=:market AND pub.shop_id=p.shop_id WHERE p.shop_id=:shop AND p.deleted_at IS NULL AND strpos(lower(p.product_name),lower(:q))>0";
        var rows=jdbc.query("SELECT "+FIELDS+from+" ORDER BY p.id LIMIT :size OFFSET :offset",args,MarketCatalogRepository::map);
        return MarketPage.of(rows,page,size,jdbc.queryForObject("SELECT count(*)"+from,args,Long.class));
    }
}
