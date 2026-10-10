package com.binhlaig.pos.admin;

public enum ShopRegion {
    MYANMAR("Asia/Yangon"),
    JAPAN("Asia/Tokyo");

    private final String timezone;

    ShopRegion(String timezone) {
        this.timezone = timezone;
    }

    public String getTimezone() {
        return timezone;
    }
}
