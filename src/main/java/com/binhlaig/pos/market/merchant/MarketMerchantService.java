package com.binhlaig.pos.market.merchant;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.user.*;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.market.config.MarketSettings;
import com.binhlaig.pos.market.shop.*;
import com.binhlaig.pos.market.shop.dto.*;
import com.binhlaig.pos.market.catalog.*;
import com.binhlaig.pos.market.catalog.dto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.net.URI;
import static org.springframework.http.HttpStatus.*;

@Service @RequiredArgsConstructor
public class MarketMerchantService {
    private final MarketSettings settings;
    private final UserRepository users;
    private final MarketShopRepository stores;
    private final ShopRepository shops;
    private final PlanLimitService plans;
    private final ShopFeatureService features;
    private final MarketCatalogRepository catalog;
    private final NamedParameterJdbcTemplate jdbc;

    private User owner(Authentication auth) {
        settings.requireAvailable();
        User user=AccountPrincipal.require(auth).requireUser(users);
        if(user.getRole()!=Role.ADMIN) throw new ResponseStatusException(FORBIDDEN,"Shop owner required");
        return user;
    }
    private void lock(long shop) {
        if(jdbc.queryForList("SELECT id FROM shops WHERE id=:id FOR UPDATE",Map.of("id",shop)).isEmpty())
            throw new ResponseStatusException(NOT_FOUND,"POS shop not found");
    }
    private MarketShop store(long shop) {
        return stores.byShop(shop).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Online store not registered"));
    }
    private void eligible(long shop) {
        try { plans.assertShopCanUsePos(shop); }
        catch (IllegalArgumentException ex) { throw new ResponseStatusException(FORBIDDEN,"POS subscription is not eligible"); }
        features.requireFeature(shop,FeatureKey.PRODUCTS);
    }
    private void currency(long shop,String value) {
        Shop pos=shops.findById(shop).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"POS shop not found"));
        String expected=pos.getRegion()==null ? "" : switch(pos.getRegion()) {
            case MYANMAR->"MMK"; case JAPAN->"JPY"; case THAILAND->"THB";
        };
        var configured=jdbc.queryForList("SELECT currency_code FROM shop_settings WHERE shop_id=:id",Map.of("id",shop),String.class);
        if(!expected.equals(value) || (!configured.isEmpty() && !configured.getFirst().equals(value)))
            throw new ResponseStatusException(CONFLICT,"Currency must match POS region and pricing configuration");
    }
    private static void image(String value) {
        if(value==null || value.isEmpty()) return;
        try {
            URI uri=URI.create(value);
            if(value.startsWith("/uploads/") && !value.contains("..") && !value.contains("\\")) return;
            if("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null) return;
        } catch(IllegalArgumentException ignored) { }
        throw new ResponseStatusException(BAD_REQUEST,"Image must use HTTPS or /uploads/");
    }
    private static String name(String value) {
        if(value==null || value.isBlank()) throw new ResponseStatusException(BAD_REQUEST,"Store name required");
        return value.trim();
    }
    private void audit(User u,String action,Long product) {
        var args=new HashMap<String,Object>(); args.put("shop",u.getShopId()); args.put("actor",u.getId()); args.put("action",action); args.put("product",product);
        jdbc.update("INSERT INTO market_audit_events(shop_id,actor_user_id,action,product_id) VALUES(:shop,:actor,:action,:product)",args);
    }
    @Transactional(readOnly=true)
    public MarketShop get(Authentication auth) { return store(owner(auth).getShopId()); }

    @Transactional
    public MarketShop create(Authentication auth,MarketStoreRequest r) {
        User u=owner(auth); long shop=u.getShopId(); lock(shop); eligible(shop);
        if(stores.byShop(shop).isPresent()) throw new ResponseStatusException(CONFLICT,"Online store already exists");
        String slug=MarketShopService.slug(r.slug());
        if(r.currency()==null) throw new ResponseStatusException(BAD_REQUEST,"Currency required");
        currency(shop,r.currency()); image(r.logoUrl()); image(r.coverImageUrl());
        var args=new HashMap<String,Object>(); args.put("shop",shop); args.put("slug",slug); args.put("name",name(r.name()));
        args.put("description",r.description()); args.put("logo",r.logoUrl()); args.put("cover",r.coverImageUrl()); args.put("currency",r.currency());
        args.put("delivery",Boolean.TRUE.equals(r.deliveryEnabled())); args.put("pickup",Boolean.TRUE.equals(r.pickupEnabled()));
        jdbc.update("""
            INSERT INTO market_shops(shop_id,slug,display_name,description,logo_url,cover_image_url,currency,delivery_enabled,pickup_enabled)
            VALUES(:shop,:slug,:name,:description,:logo,:cover,:currency,:delivery,:pickup)
            """,args);
        audit(u,"STORE_REGISTERED",null); return store(shop);
    }
    @Transactional
    public MarketShop update(Authentication auth,MarketStoreRequest r) {
        User u=owner(auth); long shop=u.getShopId(); lock(shop); eligible(shop); MarketShop old=store(shop);
        image(r.logoUrl()); image(r.coverImageUrl()); String currency=r.currency()==null?old.currency():r.currency(); currency(shop,currency);
        var args=new HashMap<String,Object>(); args.put("shop",shop);
        args.put("slug",r.slug()==null?old.slug():MarketShopService.slug(r.slug())); args.put("name",r.name()==null?old.name():name(r.name()));
        args.put("description",r.description()==null?old.description():r.description()); args.put("logo",r.logoUrl()==null?old.logoUrl():r.logoUrl());
        args.put("cover",r.coverImageUrl()==null?old.coverImageUrl():r.coverImageUrl()); args.put("currency",currency);
        args.put("delivery",r.deliveryEnabled()==null?old.deliveryEnabled():r.deliveryEnabled()); args.put("pickup",r.pickupEnabled()==null?old.pickupEnabled():r.pickupEnabled());
        jdbc.update("""
            UPDATE market_shops SET slug=:slug,display_name=:name,description=:description,logo_url=:logo,cover_image_url=:cover,
            currency=:currency,delivery_enabled=:delivery,pickup_enabled=:pickup,updated_at=now() WHERE shop_id=:shop
            """,args);
        audit(u,"STORE_UPDATED",null); return store(shop);
    }
    @Transactional
    public MarketShop publication(Authentication auth,boolean published) {
        User u=owner(auth); long shop=u.getShopId(); lock(shop); MarketShop s=store(shop);
        if(published) { eligible(shop); currency(shop,s.currency());
            if(!s.status().equals("ACTIVE")) throw new ResponseStatusException(FORBIDDEN,"Store is not active"); }
        jdbc.update("UPDATE market_shops SET published=:published,updated_at=now() WHERE shop_id=:shop",Map.of("published",published,"shop",shop));
        audit(u,published?"STORE_PUBLISHED":"STORE_UNPUBLISHED",null); return store(shop);
    }
    @Transactional(readOnly=true)
    public MarketPage<MarketProductResponse> products(Authentication auth,String search,int page,int size) {
        User u=owner(auth); MarketShopService.validatePage(page,size,search);
        long market=stores.byShop(u.getShopId()).map(s->Long.parseLong(s.id())).orElse(0L);
        return catalog.merchantProducts(u.getShopId(),market,search,page,size);
    }
    @Transactional
    public Map<String,Object> productPublication(Authentication auth,long product,boolean published) {
        User u=owner(auth); long shop=u.getShopId(); lock(shop); MarketShop s=store(shop);
        var args=Map.of("shop",shop,"market",Long.parseLong(s.id()),"product",product,"published",published);
        // Lock the authoritative tenant product; unpublication remains possible for deleted products.
        if(jdbc.queryForList("SELECT id FROM products WHERE id=:product AND shop_id=:shop FOR UPDATE",args).isEmpty())
            throw new ResponseStatusException(NOT_FOUND,"Product not found in your shop");
        if(published) {
            eligible(shop); currency(shop,s.currency());
            if(!s.status().equals("ACTIVE")) throw new ResponseStatusException(FORBIDDEN,"Store is not active");
            if(jdbc.queryForObject("SELECT count(*) FROM products p WHERE p.id=:product AND p.shop_id=:shop AND "+MarketCatalogRepository.SALEABLE,args,Long.class)!=1L)
                throw new ResponseStatusException(CONFLICT,"Product is not saleable");
        }
        jdbc.update("""
            INSERT INTO market_publications(market_shop_id,shop_id,product_id,published) VALUES(:market,:shop,:product,:published)
            ON CONFLICT(market_shop_id,product_id) DO UPDATE SET published=EXCLUDED.published,updated_at=now()
            """,args);
        audit(u,published?"PRODUCT_PUBLISHED":"PRODUCT_UNPUBLISHED",product);
        return Map.of("productId",Long.toString(product),"published",published);
    }
}
