package com.binhlaig.pos.market.shop.dto;
import jakarta.validation.constraints.*;

// Nullable fields support PATCH. Creation additionally requires name, slug and currency.
public record MarketStoreRequest(@Size(max=180) String name,@Size(max=80) String slug,
        @Size(max=2000) String description,@Size(max=512) String logoUrl,@Size(max=512) String coverImageUrl,
        @Pattern(regexp="MMK|THB|JPY") String currency,Boolean deliveryEnabled,Boolean pickupEnabled) { }
