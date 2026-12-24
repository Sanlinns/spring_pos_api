package com.binhlaig.pos.market.catalog.dto;
import java.util.List;
public record MarketProductsResponse(String shopSlug,String currency,List<MarketProductResponse> products,
        int page,int size,long totalElements,long totalPages) { }
