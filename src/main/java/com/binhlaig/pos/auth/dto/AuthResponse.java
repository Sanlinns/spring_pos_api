package com.binhlaig.pos.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {

    private String token;
    private String tokenType;

    private String username;
    private String role;

    private com.binhlaig.pos.admin.ShopRegion region;
    private Long shopId;
    private String shopCode;
    private String businessType;

    // ✅ ADD THIS (important for staff)
    private Long staffId;

    private String imageUrl;

    private String shopStatus;
    private String subscriptionPlan;
    private LocalDate subscriptionEndDate;
    private PlanFeaturesDto features;
    private PlanLimitsDto limits;
    public String getCurrencyCode() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).code(); }
    public String getCurrencySymbol() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).symbol(); }
    public int getCurrencyDecimalDigits() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).digits(); }
    public String getCurrencyPosition() { return com.binhlaig.pos.shop.RegionCurrency.forRegion(region).position(); }public String getTimezone() { return region == null ? null : region.getTimezone(); }}
