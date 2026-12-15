package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.modules.product.StockRequestService;
import com.binhlaig.pos.modules.productcategory.CatalogAccess;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogAccessTest {
    @Test void realOwnerContextFeatureAndSubscriptionGuardsCannotBeBypassedByStaffAdminLabels() {
        var users=mock(UserRepository.class); var staff=mock(StaffRepository.class); var shops=mock(ShopRepository.class);
        var accounts=new AccountContextService(users,staff,shops); var features=mock(ShopFeatureService.class);
        var plans=mock(PlanLimitService.class); var locks=mock(StockRequestService.class);
        var guard=new CatalogAccess(accounts,features,plans,locks);
        when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).build()));
        var owner=User.builder().id(1L).shopId(10L).role(Role.ADMIN).username("owner").build();
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        var auth=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID()),null,List.of());
        assertThat(guard.owner(auth,true).getShopId()).isEqualTo(10L);
        verify(locks).lockShop(10L); verify(plans).assertShopCanUsePos(10L); verify(features).requireFeature(10L,FeatureKey.PRODUCTS);
        var member=new Staff(); member.setShopId(10L); member.setRole("ADMIN"); when(staff.findById(2L)).thenReturn(Optional.of(member));
        var staffAuth=new UsernamePasswordAuthenticationToken(new AccountPrincipal(AccountPrincipal.AccountType.STAFF,2L,10L,UUID.randomUUID()),null,List.of());
        assertThatThrownBy(()->guard.owner(staffAuth,true)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        owner.setShopId(20L); assertThatThrownBy(()->guard.owner(auth,true)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        owner.setShopId(10L); doThrow(new FeatureDisabledException()).when(features).requireFeature(10L,FeatureKey.PRODUCTS);
        assertThatThrownBy(()->guard.owner(auth,false)).isInstanceOf(FeatureDisabledException.class);
        reset(features); doThrow(new IllegalStateException("Subscription inactive")).when(plans).assertShopCanUsePos(10L);
        assertThatThrownBy(()->guard.owner(auth,false)).isInstanceOf(IllegalStateException.class); verifyNoInteractions(features);
    }
}
