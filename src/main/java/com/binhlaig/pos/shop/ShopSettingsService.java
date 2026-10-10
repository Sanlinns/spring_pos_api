package com.binhlaig.pos.shop;

import com.binhlaig.pos.shop.dto.ShopSettingsRequest;
import com.binhlaig.pos.shop.dto.ShopSettingsResponse;
import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class ShopSettingsService {

    private final ShopSettingsRepository shopSettingsRepository;
    private final AccountContextService accounts;

    public ShopSettingsResponse getSettings(Authentication authentication) {
        AccountContextService.Context loginUser = accounts.resolve(authentication);

        ShopSettings settings = shopSettingsRepository.findByShopId(loginUser.getShopId())
                .orElseGet(() -> createDefaultSettings(loginUser));

        return toResponse(settings, loginUser.shop().getRegion());
    }

    public ShopSettingsResponse updateSettings(
            ShopSettingsRequest request,
            Authentication authentication
    ) {
        AccountContextService.Context loginUser = accounts.requireOwner(authentication);

        ShopSettings settings = shopSettingsRepository.findByShopId(loginUser.getShopId())
                .orElseGet(() -> createDefaultSettings(loginUser));

        if (request.shopName() != null) {
            settings.setShopName(request.shopName().trim());
        }

        if (request.address() != null) {
            settings.setAddress(request.address().trim());
        }

        if (request.phone() != null) {
            settings.setPhone(request.phone().trim());
        }

        // Normalize conflicting client values against the authenticated shop.
        RegionCurrency.forRegion(loginUser.shop().getRegion()).apply(settings);

        if (request.taxPercent() != null) {
            BigDecimal tax = request.taxPercent();

            if (tax.compareTo(BigDecimal.ZERO) < 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "taxPercent cannot be negative"
                );
            }

            settings.setTaxPercent(tax);
        }

        ShopSettings saved = shopSettingsRepository.save(settings);
        return toResponse(saved, loginUser.shop().getRegion());
    }

    private ShopSettings createDefaultSettings(AccountContextService.Context user) {
        ShopSettings settings = ShopSettings.builder()
                .shopId(user.getShopId())
                .shopCode(user.getShopCode())
                .shopName(user.getShopName())
                .address(user.getAddress())
                .phone(null)
                .taxPercent(BigDecimal.ZERO)
                .build();

        RegionCurrency.forRegion(user.shop().getRegion()).apply(settings);
        return shopSettingsRepository.save(settings);
    }

    private ShopSettingsResponse toResponse(ShopSettings s, com.binhlaig.pos.admin.ShopRegion region) {
        var currency = RegionCurrency.forRegion(region);
        return new ShopSettingsResponse(
                s.getShopId(),
                s.getShopCode(),
                s.getShopName(),
                s.getAddress(),
                s.getPhone(),
                currency.code(),
                currency.symbol(),
                currency.digits(),
                currency.position(),
                s.getTaxPercent(),
                region
        );
    }
}