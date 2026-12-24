package com.binhlaig.pos.market.customer;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequiredArgsConstructor @RequestMapping("/api/market/customer")
public class MarketCustomerController {
    private final MarketCustomerService service;
    @PostMapping("/me") public MarketCustomer sync(Authentication auth) { return service.sync(auth); }
}
