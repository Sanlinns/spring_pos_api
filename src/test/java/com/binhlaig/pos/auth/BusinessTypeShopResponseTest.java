package com.binhlaig.pos.auth;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.me.MeService;
import com.binhlaig.pos.me.dto.UpdateMyShopRequest;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.user.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class BusinessTypeShopResponseTest {
    @ParameterizedTest @EnumSource(AccountPrincipal.AccountType.class)
    void authenticatedShopAndFeaturesReadCurrentDatabaseType(AccountPrincipal.AccountType accountType) throws Exception {
        var users = mock(UserRepository.class);
        var shops = mock(ShopRepository.class);
        var accounts = mock(AccountContextService.class);
        var features = mock(ShopFeatureRepository.class);
        var principal = new AccountPrincipal(accountType, 1L, 10L, UUID.randomUUID());
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, List.of());
        var shop = Shop.builder().id(10L).shopCode("SHOP").businessType("FACTORY").build();
        var user = User.builder().id(1L).shopId(10L).role(Role.ADMIN).businessType(BusinessType.FACTORY).build();
        when(accounts.resolve(authentication)).thenReturn(new AccountContextService.Context(principal, shop, "owner", "Owner", "ADMIN"));
        var me = new MeService(users, shops, null, null, null, null, null, null, null, accounts);
        assertThat(me.getMyShop(authentication).getBusinessType()).isEqualTo("FACTORY");
        when(shops.findById(10L)).thenReturn(Optional.of(shop));
        when(features.findByShopId(10L)).thenReturn(Optional.of(ShopFeature.builder()
                .shopId(10L).shopCode("SHOP").staffEnabled(false).build()));
        var response = new ShopFeatureService(features, shops, users, mock(JwtService.class))
                .getOrCreateForCurrentShop(10L, "SHOP");
        assertThat(response.getBusinessType()).isEqualTo("FACTORY");
        assertThat(response.getStaffEnabled()).isFalse();
        // Unrecognized request fields follow Spring's existing ignore-unknown policy.
        var mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var request = mapper.readValue("{\"businessType\":\"SUPERMARKET\"}", UpdateMyShopRequest.class);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        if (accountType == AccountPrincipal.AccountType.USER) {
            when(users.save(user)).thenReturn(user);
            assertThat(me.updateMyShop(authentication, request).getBusinessType()).isEqualTo("FACTORY");
            assertThat(me.getProfile(authentication).getBusinessType()).isEqualTo("FACTORY");
        } else {
            assertThatThrownBy(() -> me.updateMyShop(authentication, request))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
        assertThat(shop.getBusinessType()).isEqualTo("FACTORY");
        assertThat(user.getBusinessType()).isEqualTo(BusinessType.FACTORY);
    }
}
