package com.binhlaig.pos.modules.productcategory;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class CatalogException extends ResponseStatusException {
    private final String code;
    public CatalogException(HttpStatus status,String code,String message) { super(status,message); this.code=code; }
    public String getCode() { return code; }
    public static CatalogException invalid(String code,String message) { return new CatalogException(HttpStatus.BAD_REQUEST,code,message); }
    public static CatalogException conflict(String code,String message) { return new CatalogException(HttpStatus.CONFLICT,code,message); }
    public static CatalogException missing(String code,String message) { return new CatalogException(HttpStatus.NOT_FOUND,code,message); }
}
