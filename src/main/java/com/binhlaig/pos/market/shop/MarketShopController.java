package com.binhlaig.pos.market.shop;
import com.binhlaig.pos.market.catalog.dto.MarketPage;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor @RequestMapping("/api/market/shops")
public class MarketShopController {
    private final MarketShopService service;
    @GetMapping public MarketPage<MarketShop> list(@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="24") int size) {
        return service.list(search,page,size);
    }
    @GetMapping("/{slug}") public MarketShop get(@PathVariable String slug) { return service.get(slug); }
}
