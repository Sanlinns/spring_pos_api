package com.binhlaig.pos.market.catalog;
import com.binhlaig.pos.market.catalog.dto.*;
import com.binhlaig.pos.market.shop.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @RequiredArgsConstructor @Transactional(readOnly=true)
public class MarketCatalogService {
    private final MarketShopService shops;
    private final MarketCatalogRepository catalog;
    public MarketProductsResponse products(String slug,String search,String category,int page,int size) {
        MarketShopService.validatePage(page,size,search);
        if(category.length()>64) throw new ResponseStatusException(BAD_REQUEST,"Invalid category");
        var shop=shops.get(slug); var p=catalog.products(slug,search,category,page,size);
        return new MarketProductsResponse(slug,shop.currency(),p.items(),page,size,p.totalElements(),p.totalPages());
    }
    public MarketProductResponse product(String slug,long id) {
        shops.get(slug);
        return catalog.product(slug,id).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Product not found"));
    }
    public MarketPage<String> categories(String slug,int page,int size) {
        MarketShopService.validatePage(page,size,""); shops.get(slug); return catalog.categories(slug,page,size);
    }
}
