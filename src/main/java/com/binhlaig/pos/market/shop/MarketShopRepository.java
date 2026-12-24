package com.binhlaig.pos.market.shop;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository @RequiredArgsConstructor
public class MarketShopRepository {
    private final NamedParameterJdbcTemplate jdbc;
    // One query applies entitlement, currency and status checks to every public catalog read.
    public static final String ELIGIBLE="""
        m.status='ACTIVE' AND m.published=true AND s.status IN ('ACTIVE','TRIAL')
        AND (s.subscription_end_date IS NULL OR s.subscription_end_date >= (CURRENT_TIMESTAMP AT TIME ZONE s.timezone)::date)
        AND COALESCE(f.products_enabled,true)=true
        AND m.currency=CASE s.region WHEN 'MYANMAR' THEN 'MMK' WHEN 'JAPAN' THEN 'JPY' WHEN 'THAILAND' THEN 'THB' ELSE '' END
        AND (ss.currency_code IS NULL OR ss.currency_code=m.currency)
        """;
    public static final String PUBLIC_FROM="""
        FROM market_shops m JOIN shops s ON s.id=m.shop_id
        LEFT JOIN shop_features f ON f.shop_id=s.id LEFT JOIN shop_settings ss ON ss.shop_id=s.id
        """;
    public static MarketShop map(ResultSet r,int row) throws SQLException {
        return new MarketShop(r.getString("id"),r.getString("shop_id"),r.getString("slug"),r.getString("display_name"),
            r.getString("description"),r.getString("logo_url"),r.getString("cover_image_url"),r.getString("currency"),
            r.getString("status"),r.getBoolean("published"),r.getBoolean("delivery_enabled"),r.getBoolean("pickup_enabled"));
    }
    public Optional<MarketShop> byShop(long id) {
        return jdbc.query("SELECT * FROM market_shops WHERE shop_id=:id",Map.of("id",id),MarketShopRepository::map).stream().findFirst();
    }
    public Optional<MarketShop> visible(String slug) {
        return jdbc.query("SELECT m.* "+PUBLIC_FROM+" WHERE "+ELIGIBLE+" AND m.slug=:slug",Map.of("slug",slug),MarketShopRepository::map).stream().findFirst();
    }
    public List<MarketShop> list(String search,int page,int size) {
        return jdbc.query("SELECT m.* "+PUBLIC_FROM+" WHERE "+ELIGIBLE+
            " AND strpos(lower(m.display_name),lower(:q))>0 ORDER BY m.id LIMIT :size OFFSET :offset",
            Map.of("q",search,"size",size,"offset",(long)page*size),MarketShopRepository::map);
    }
    public long count(String search) {
        return jdbc.queryForObject("SELECT count(*) "+PUBLIC_FROM+" WHERE "+ELIGIBLE+
            " AND strpos(lower(m.display_name),lower(:q))>0",Map.of("q",search),Long.class);
    }
}
