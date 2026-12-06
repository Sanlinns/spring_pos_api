package com.binhlaig.pos.receipt.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class ReceiptVoidException extends ResponseStatusException {
    private final String code;
    public ReceiptVoidException(HttpStatus status, String code, String message) {
        super(status, message);
        this.code = code;
    }
    public String getCode() { return code; }
}
