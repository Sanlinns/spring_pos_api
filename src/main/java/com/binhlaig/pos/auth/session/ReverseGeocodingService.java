package com.binhlaig.pos.auth.session;

import java.util.Optional;

public interface ReverseGeocodingService {
    Optional<Address> reverse(double latitude, double longitude);
    record Address(String country, String region, String city, String district) {
        public Address {
            country = clean(country); region = clean(region); city = clean(city); district = clean(district);
        }
        private static String clean(String value) {
            if (value == null) return null;
            String cleaned = value.replaceAll("[\\p{Cntrl}]", "").trim();
            return cleaned.isEmpty() ? null : cleaned.substring(0, Math.min(120, cleaned.length()));
        }
    }
}
