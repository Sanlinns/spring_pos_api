package com.binhlaig.pos.shop;

import com.binhlaig.pos.admin.ShopRegion;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class RegionCurrencyTest {
    @Test void japanOverridesLegacyMyanmarSettings() {
        var settings = ShopSettings.builder().currencyCode("MMK").currencySymbol("Ks")
                .currencyDecimalDigits(2).currencyPosition("AFTER").build();
        RegionCurrency.forRegion(ShopRegion.JAPAN).apply(settings);
        assertThat(settings.getCurrencyCode()).isEqualTo("JPY");
        assertThat(settings.getCurrencySymbol()).isEqualTo("¥");
        assertThat(settings.getCurrencyDecimalDigits()).isZero();
        assertThat(settings.getCurrencyPosition()).isEqualTo("BEFORE");
    }
    @Test void myanmarOverridesLegacyJapanSettings() {
        var settings = ShopSettings.builder().currencyCode("JPY").currencySymbol("¥")
                .currencyDecimalDigits(2).currencyPosition("BEFORE").build();
        RegionCurrency.forRegion(ShopRegion.MYANMAR).apply(settings);
        assertThat(settings.getCurrencyCode()).isEqualTo("MMK");
        assertThat(settings.getCurrencySymbol()).isEqualTo("Ks");
        assertThat(settings.getCurrencyDecimalDigits()).isZero();
        assertThat(settings.getCurrencyPosition()).isEqualTo("AFTER");
    }
    @Test void missingRegionIsAnExplicitError() {
        assertThatThrownBy(() -> RegionCurrency.forRegion(null)).isInstanceOf(ResponseStatusException.class);
    }
}
