package com.binhlaig.pos.admin.dto;

import com.binhlaig.pos.admin.ShopRegion;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record AdminShopResponse(
        Long id,
        String shopCode,
        String shopName,
        String address,
        String businessType,
        String status,
        String subscriptionPlan,
        LocalDate subscriptionStartDate,
        LocalDate subscriptionEndDate,
        String suspendedReason,
        OffsetDateTime suspendedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        ShopRegion region,
        String timezone
) {
    public String getCurrencyCode() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).code(); }
    public String getCurrencySymbol() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).symbol(); }
    public int getCurrencyDecimalDigits() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).digits(); }
    public String getCurrencyPosition() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).position(); }}
