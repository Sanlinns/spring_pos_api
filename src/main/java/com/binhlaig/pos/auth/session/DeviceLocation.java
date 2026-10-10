package com.binhlaig.pos.auth.session;

/** Optional display/audit metadata, never an authentication factor. Invalid input is ignored. */
public record DeviceLocation(Double latitude, Double longitude, Double accuracy) {
    public static final DeviceLocation NONE = new DeviceLocation(null, null, null);
    public static DeviceLocation from(Double latitude, Double longitude, Double accuracy) {
        var value = new DeviceLocation(latitude, longitude, accuracy);
        return value.valid() ? value : NONE;
    }
    public boolean valid() {
        return latitude != null && longitude != null && Double.isFinite(latitude) && Double.isFinite(longitude)
                && latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180
                && (accuracy == null || (Double.isFinite(accuracy) && accuracy >= 0));
    }
}
