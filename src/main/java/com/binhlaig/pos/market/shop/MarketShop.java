package com.binhlaig.pos.market.shop;

// Deliberately contains only storefront fields; never serialize a POS Shop entity.
public record MarketShop(String id,String shopId,String slug,String name,String description,
        String logoUrl,String coverImageUrl,String currency,String status,boolean published,
        boolean deliveryEnabled,boolean pickupEnabled) { }
