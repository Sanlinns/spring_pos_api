package com.binhlaig.pos.market.merchant;
import com.binhlaig.pos.market.shop.*;
import com.binhlaig.pos.market.shop.dto.*;
import com.binhlaig.pos.market.catalog.dto.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor @RequestMapping("/api/market/merchant")
public class MarketMerchantController {
    private final MarketMerchantService service;
    @GetMapping("/store") public MarketShop get(Authentication a) { return service.get(a); }
    @PostMapping("/store") @ResponseStatus(HttpStatus.CREATED)
    public MarketShop create(Authentication a,@Valid @RequestBody MarketStoreRequest r) { return service.create(a,r); }
    @PatchMapping("/store") public MarketShop update(Authentication a,@Valid @RequestBody MarketStoreRequest r) { return service.update(a,r); }
    @PatchMapping("/store/publication") public MarketShop publication(Authentication a,@Valid @RequestBody MarketPublicationRequest r) {
        return service.publication(a,r.published());
    }
    @GetMapping("/products") public MarketPage<MarketProductResponse> products(Authentication a,@RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="24") int size) { return service.products(a,search,page,size); }
    @PutMapping("/products/{productId}/publication") public Map<String,Object> product(Authentication a,@PathVariable long productId,
            @Valid @RequestBody MarketPublicationRequest r) { return service.productPublication(a,productId,r.published()); }
}
