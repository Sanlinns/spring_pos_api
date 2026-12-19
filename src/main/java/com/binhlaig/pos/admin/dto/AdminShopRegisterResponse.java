package com.binhlaig.pos.admin.dto;

import com.binhlaig.pos.admin.ShopRegion;

public record AdminShopRegisterResponse(
        String message,
        String username,
        String email,
        String phone,
        String role,
        Long shopId,
        String shopCode,
        String shopName,
        String address,
        ShopRegion region,
        String timezone
) {
    public String getCurrencyCode() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).code(); }
    public String getCurrencySymbol() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).symbol(); }
    public int getCurrencyDecimalDigits() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).digits(); }
    public String getCurrencyPosition() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).position(); }}
