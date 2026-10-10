package com.binhlaig.pos.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password,
        @NotBlank String shopCode,
        Double latitude, Double longitude, Double locationAccuracy
) {
    public LoginRequest(String username, String password, String shopCode) {
        this(username, password, shopCode, null, null, null);
    }
}
