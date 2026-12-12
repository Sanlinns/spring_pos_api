package com.binhlaig.pos.modules.purchase;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class PurchaseException extends ResponseStatusException {
    private final String code;
    public PurchaseException(HttpStatus status, String code, String message) {
        super(status, message); this.code = code;
    }
    public String getCode() { return code; }
    public static PurchaseException invalid(String code, String message) {
        return new PurchaseException(HttpStatus.BAD_REQUEST, code, message);
    }
    public static PurchaseException conflict(String code, String message) {
        return new PurchaseException(HttpStatus.CONFLICT, code, message);
    }
}
