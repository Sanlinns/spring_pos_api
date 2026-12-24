package com.binhlaig.pos.market.catalog.dto;
import java.util.List;
public record MarketPage<T>(List<T> items,int page,int size,long totalElements,long totalPages) {
    public static <T> MarketPage<T> of(List<T> items,int page,int size,long total) {
        return new MarketPage<>(items,page,size,total,(total+size-1)/size);
    }
}
