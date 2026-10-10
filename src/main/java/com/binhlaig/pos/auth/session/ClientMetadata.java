package com.binhlaig.pos.auth.session;

public record ClientMetadata(String ipAddress, String countryCode, String region, String city, String userAgent) {
    public static final ClientMetadata EMPTY = new ClientMetadata(null, null, null, null, null);
    public ClientMetadata {
        ipAddress = clean(ipAddress, 45); countryCode = clean(countryCode, 10);
        region = clean(region, 120); city = clean(city, 120); userAgent = clean(userAgent, 512);
    }
    private static String clean(String value, int max) {
        if (value == null) return null;
        String cleaned = value.replaceAll("[\\p{Cntrl}]", "").trim();
        return cleaned.isEmpty() ? null : cleaned.substring(0, Math.min(max, cleaned.length()));
    }
}
