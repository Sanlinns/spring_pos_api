package com.binhlaig.pos.market.shop.dto;
import jakarta.validation.constraints.NotNull;
public record MarketPublicationRequest(@NotNull Boolean published) { }
