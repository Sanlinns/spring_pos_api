package com.binhlaig.pos.common;

import com.binhlaig.pos.admin.ShopRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ShopTime {
    public static final String DEFAULT_TIMEZONE = "Asia/Yangon";
    private static final Set<String> SUPPORTED = Set.of(DEFAULT_TIMEZONE, "Asia/Tokyo", "Asia/Bangkok");
    private final ShopRepository shops;

    public static String validate(String timezone) {
        try {
            ZoneId.of(timezone == null ? "" : timezone);
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("Invalid timezone", ex);
        }
        if (!SUPPORTED.contains(timezone)) throw new IllegalArgumentException("Unsupported shop timezone");
        return timezone;
    }

    // Callers pass only a shop ID already resolved from their authenticated context.
    public ZoneId zone(Long authenticatedShopId) {
        var shop = shops.findById(authenticatedShopId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Shop not found"));
        return ZoneId.of(validate(shop.getTimezone()));
    }

    public LocalDate workDate(Long authenticatedShopId, Instant event) {
        return event.atZone(zone(authenticatedShopId)).toLocalDate();
    }
}
