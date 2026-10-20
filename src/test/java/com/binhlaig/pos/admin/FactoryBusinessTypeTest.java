package com.binhlaig.pos.admin;

import com.binhlaig.pos.admin.dto.ChangeBusinessTypeRequest;
import com.binhlaig.pos.storage.FileStorageService;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class FactoryBusinessTypeTest {
    final ShopRepository shops = mock(ShopRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final AdminShopService service = new AdminShopService(shops, users,
            mock(PasswordEncoder.class), mock(FileStorageService.class));

    @ParameterizedTest @EnumSource(BusinessType.class)
    void registersEverySupportedType(BusinessType type) throws Exception {
        service.registerShop("owner", "owner@example.com", null, "test-password", "ADMIN",
                10L, "SHOP", "Shop", "Address", type.name(), ShopRegion.MYANMAR,
                "TRIAL", "TRIAL", 14, null);
        verify(shops).save(argThat(shop -> type.name().equals(shop.getBusinessType())));
        verify(users).saveAndFlush(argThat(user -> type == user.getBusinessType()));
    }

    @Test void updateSynchronizesOnlyTargetShopUsers() {
        Shop shop = Shop.builder().id(10L).businessType("SUPERMARKET").build();
        User first = User.builder().shopId(10L).businessType(BusinessType.SUPERMARKET).build();
        User second = User.builder().shopId(10L).businessType(BusinessType.RESTAURANT).build();
        when(shops.findById(10L)).thenReturn(Optional.of(shop));
        when(users.findAllByShopId(10L)).thenReturn(List.of(first, second));
        when(shops.save(shop)).thenReturn(shop);
        assertThat(service.changeBusinessType(10L, new ChangeBusinessTypeRequest("factory")).businessType()).isEqualTo("FACTORY");
        assertThat(first.getBusinessType()).isEqualTo(BusinessType.FACTORY);
        assertThat(second.getBusinessType()).isEqualTo(BusinessType.FACTORY);
        verify(users).findAllByShopId(10L);
        verifyNoMoreInteractions(users);
    }

    @Test void invalidTypeIsBadRequestAndNeverWrites() {
        assertThatThrownBy(() -> service.changeBusinessType(10L, new ChangeBusinessTypeRequest("UNKNOWN")))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode().value()).isEqualTo(400);
                    assertThat(ex.getReason()).isEqualTo("Invalid business type: UNKNOWN");
                });
        verifyNoInteractions(shops, users);
    }
}
