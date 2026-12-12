package com.binhlaig.pos.modules.purchase;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PurchaseOwnerContextTest {
    @Test void ownerResolutionRejectsCashierStaffAndCrossShopIdentity() {
        var users=mock(UserRepository.class); var staff=mock(StaffRepository.class); var shops=mock(ShopRepository.class);
        var accounts=new AccountContextService(users,staff,shops);
        when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).build()));
        var user=User.builder().id(1L).shopId(10L).role(Role.CASHIER).username("cashier").build();
        when(users.findById(1L)).thenReturn(Optional.of(user));
        var auth=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID()),null,List.of());
        assertThatThrownBy(()->accounts.requireOwner(auth)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        user.setRole(Role.ADMIN); assertThat(accounts.requireOwner(auth).getShopId()).isEqualTo(10L);
        user.setShopId(20L); assertThatThrownBy(()->accounts.requireOwner(auth)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        Staff member=new Staff(); member.setShopId(10L); member.setRole("ADMIN"); member.setFullName("Staff");
        when(staff.findById(1L)).thenReturn(Optional.of(member));
        var staffAuth=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.STAFF,1L,10L,UUID.randomUUID()),null,List.of());
        assertThatThrownBy(()->accounts.requireOwner(staffAuth)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->accounts.requireOwner(null)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
