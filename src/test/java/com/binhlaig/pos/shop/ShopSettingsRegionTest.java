package com.binhlaig.pos.shop;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.AccountContextService;
import com.binhlaig.pos.shop.dto.ShopSettingsRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.core.Authentication;
import java.math.BigDecimal;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopSettingsRegionTest {
    @ParameterizedTest @EnumSource(ShopRegion.class)
    void readsAndWritesIgnoreConflictingSavedAndRequestedCurrency(ShopRegion region) {
        var repository = mock(ShopSettingsRepository.class);
        var accounts = mock(AccountContextService.class);
        var auth = mock(Authentication.class);
        var shop = Shop.builder().id(7L).region(region).build();
        var principal = new com.binhlaig.pos.auth.AccountPrincipal(
                com.binhlaig.pos.auth.AccountPrincipal.AccountType.USER, 1L, 7L, java.util.UUID.randomUUID());
        var context = new AccountContextService.Context(principal, shop, "owner", "Owner", "ADMIN");
        when(accounts.resolve(auth)).thenReturn(context);
        when(accounts.requireOwner(auth)).thenReturn(context);
        var saved = ShopSettings.builder().shopId(7L).currencyCode("USD").currencySymbol("$")
                .currencyDecimalDigits(2).currencyPosition("AFTER").taxPercent(BigDecimal.ZERO).build();
        when(repository.findByShopId(7L)).thenReturn(Optional.of(saved));
        when(repository.save(saved)).thenReturn(saved);
        var service = new ShopSettingsService(repository, accounts);
        var expected = RegionCurrency.forRegion(region);
        var read = service.getSettings(auth);
        assertThat(read.currencyCode()).isEqualTo(expected.code());
        assertThat(read.currencySymbol()).isEqualTo(expected.symbol());
        assertThat(read.currencyDecimalDigits()).isEqualTo(RegionCurrency.forRegion(region).digits());
        assertThat(read.currencyPosition()).isEqualTo(expected.position());
        assertThat(read.region()).isEqualTo(region);
        assertThat(saved.getCurrencyCode()).isEqualTo("USD"); // GET does not rewrite history/data.
        var updated = service.updateSettings(new ShopSettingsRequest(null,null,null,"USD","$",2,"AFTER",null),auth);
        assertThat(updated.currencyCode()).isEqualTo(expected.code());
        assertThat(saved.getCurrencyCode()).isEqualTo(expected.code());
        assertThat(saved.getCurrencySymbol()).isEqualTo(expected.symbol());
        assertThat(saved.getCurrencyDecimalDigits()).isEqualTo(RegionCurrency.forRegion(region).digits());
        assertThat(saved.getCurrencyPosition()).isEqualTo(expected.position());
    }
}
