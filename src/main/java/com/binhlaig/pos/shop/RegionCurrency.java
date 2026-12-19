package com.binhlaig.pos.shop;

import com.binhlaig.pos.admin.ShopRegion;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Currency is a property of the shop's registered region, never device metadata. */
public record RegionCurrency(String code, String symbol, int digits, String position) {
    public static RegionCurrency forRegion(ShopRegion region) {
        if (region == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Shop region is required for currency");
        return switch (region) { case THAILAND -> new RegionCurrency("THB", "\u0e3f", 2, "BEFORE");
            case JAPAN -> new RegionCurrency("JPY", "¥", 0, "BEFORE");
            case MYANMAR -> new RegionCurrency("MMK", "Ks", 0, "AFTER");
        };
    }
    public void apply(ShopSettings settings) {
        settings.setCurrencyCode(code);
        settings.setCurrencySymbol(symbol);
        settings.setCurrencyDecimalDigits(digits);
        settings.setCurrencyPosition(position);
    }
}
