package com.binhlaig.pos.modules.productcategory;

import org.springframework.data.domain.*;
import org.springframework.dao.DataIntegrityViolationException;

public final class CatalogRules {
    private CatalogRules() {}
    public static String required(String value,int max,String field) {
        if(value==null || value.isBlank() || value.trim().codePointCount(0,value.trim().length())>max)
            throw CatalogException.invalid(field.equals("unit") ? "INVALID_PRODUCT_UNIT" : "INVALID_PRODUCT_MASTER",field+" must be nonblank and at most "+max+" characters");
        return value.trim();
    }
    public static Pageable page(int page,int size) {
        if(page<0 || size<1 || size>100 || (long)page*size>Integer.MAX_VALUE)
            throw CatalogException.invalid("INVALID_PAGINATION","page>=0 and size=1..100 required");
        return PageRequest.of(page,size,Sort.by("id").descending());
    }
    public static String search(String value) { return value==null ? "" : value.trim(); }
    public static String code(String value) { return required(required(value,64,"code").toUpperCase(java.util.Locale.ROOT),64,"code"); }
    public static void duplicate(DataIntegrityViolationException ex,String code) {
        for(Throwable cause=ex;cause!=null;cause=cause.getCause())
            if(cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                throw CatalogException.conflict(code,"A matching catalog definition already exists in this shop");
        throw ex;
    }
}
