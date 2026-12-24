package com.binhlaig.pos.market.catalog.dto;
import java.math.BigDecimal;
public record MarketProductResponse(String id,String name,BigDecimal price,String unit,String category,String imagePath,boolean published) { }
