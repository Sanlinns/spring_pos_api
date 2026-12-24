package com.binhlaig.pos.market.shop;

import com.binhlaig.pos.market.config.MarketSettings;
import com.binhlaig.pos.market.catalog.dto.MarketPage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @RequiredArgsConstructor @Transactional(readOnly=true)
public class MarketShopService {
    private final MarketSettings settings;
    private final MarketShopRepository shops;
    public static void validatePage(int page,int size,String search) {
        if(page<0 || page>100000 || size<1 || size>100 || search==null || search.length()>120)
            throw new ResponseStatusException(BAD_REQUEST,"Invalid pagination or search");
    }
    public static String slug(String input) {
        if(input==null || input.length()>80 || !input.matches("[a-z0-9]+(-[a-z0-9]+)*"))
            throw new ResponseStatusException(BAD_REQUEST,"Invalid slug; use lowercase letters, digits and single hyphens");
        return input;
    }
    public MarketShop get(String slug) {
        settings.requireAvailable();
        return shops.visible(slug(slug)).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Store not found"));
    }
    public MarketPage<MarketShop> list(String search,int page,int size) {
        settings.requireAvailable(); validatePage(page,size,search);
        return MarketPage.of(shops.list(search,page,size),page,size,shops.count(search));
    }
}
