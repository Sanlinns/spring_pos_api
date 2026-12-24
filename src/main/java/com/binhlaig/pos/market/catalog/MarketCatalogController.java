package com.binhlaig.pos.market.catalog;
import com.binhlaig.pos.market.catalog.dto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor @RequestMapping("/api/market/shops/{slug}")
public class MarketCatalogController {
    private final MarketCatalogService service;
    @GetMapping("/products") public MarketProductsResponse products(@PathVariable String slug,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="") String category,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="24") int size) {
        return service.products(slug,search,category,page,size);
    }
    @GetMapping("/products/{productId}") public MarketProductResponse product(@PathVariable String slug,@PathVariable long productId) {
        return service.product(slug,productId);
    }
    @GetMapping("/categories") public MarketPage<String> categories(@PathVariable String slug,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="24") int size) {
        return service.categories(slug,page,size);
    }
}
