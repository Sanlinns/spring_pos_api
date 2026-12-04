package com.binhlaig.pos.receipt.service;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.admin.Shop;
import com.binhlaig.pos.modules.product.Product;
import com.binhlaig.pos.shopfeature.ShopFeatureService;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PosPriceOverridePermissionTest {
    AccountContextService accounts=mock(AccountContextService.class);
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    ShopFeatureService features=mock(ShopFeatureService.class);
    PosPriceOverridePermissionService permissions=new PosPriceOverridePermissionService(accounts,features,jdbc);
    AccountContextService.Context context(boolean staff,Long shop) {
        return new AccountContextService.Context(new AccountPrincipal(staff?AccountPrincipal.AccountType.STAFF:AccountPrincipal.AccountType.USER,
                staff?17L:7L,shop,UUID.randomUUID()),Shop.builder().id(shop).shopCode("SHOP").businessType("SUPERMARKET").build(),"owner","Actor",staff?"STAFF":"ADMIN");
    }
    @Test void ownerCanGrantOnlyWithinAuthenticatedShop() {
        when(accounts.requireOwner(any())).thenReturn(context(false,10L));
        when(jdbc.queryForList("select id from staff where id=? and shop_id=? for update",17L,10L)).thenReturn(List.of(Map.of("id",17L)));
        permissions.set(null,17L,true);
        verify(jdbc).update(anyString(),eq(10L),eq(17L),eq(true),eq(7L));
        permissions.set(null,17L,false);
        verify(jdbc).update(anyString(),eq(10L),eq(17L),eq(false),eq(7L));
        assertThatThrownBy(() -> permissions.set(null,99L,true)).hasMessageContaining("Staff account not found in this shop");
    }
    @Test void staffIncludingManagersCannotManagePermissions() {
        when(accounts.requireOwner(any())).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN,"Owner account required"));
        assertThatThrownBy(() -> permissions.set(null,17L,true)).hasMessageContaining("403");
        assertThatThrownBy(() -> permissions.list(null)).hasMessageContaining("403");
        verifyNoInteractions(jdbc);
    }
    @Test void explicitRevocationOverridesBootstrapStaffGrant() {
        when(accounts.resolve(any())).thenReturn(context(true,10L));
        var environment=new MockEnvironment().withProperty("pos.receipts.shops.10.price-override.enabled","true")
                .withProperty("pos.receipts.shops.10.price-override.staff-ids","17");
        var policy=new PosPriceOverridePolicy(accounts,environment,jdbc);
        var product=Product.builder().shopId(10L).build();
        when(jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and staff_id=?",Boolean.class,10L,17L)).thenReturn(List.of(false));
        assertThatThrownBy(() -> policy.authorize(product,BigDecimal.TEN)).hasMessageContaining("403");
        when(jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and staff_id=?",Boolean.class,10L,17L)).thenReturn(List.of(true));
        assertThat(policy.authorize(product,BigDecimal.TEN).getStaffId()).isEqualTo(17L);
    }
    @Test void allowlistedStaffMustStillHaveShopEnabled() {
        when(accounts.resolve(any())).thenReturn(context(true,10L));
        when(jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and staff_id=?",Boolean.class,10L,17L)).thenReturn(List.of(true));
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment().withProperty("pos.receipts.shops.10.price-override.enabled","false"),jdbc);
        assertThatThrownBy(() -> policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN)).hasMessageContaining("403");
    }
    @Test void realAccountResolutionRejectsStaffPretendingToBeOwner() {
        var users=mock(com.binhlaig.pos.user.UserRepository.class);
        var staff=mock(com.binhlaig.pos.staff.repository.StaffRepository.class);
        var shops=mock(com.binhlaig.pos.admin.ShopRepository.class);
        when(shops.findById(10L)).thenReturn(Optional.of(context(false,10L).shop()));
        when(staff.findById(17L)).thenReturn(Optional.of(com.binhlaig.pos.staff.entity.Staff.builder().id(17L).shopId(10L).role("ADMIN").build()));
        var actualAccounts=new AccountContextService(users,staff,shops);
        var auth=new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(context(true,10L).principal(),"unused",
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")));
        var service=new PosPriceOverridePermissionService(actualAccounts,features,jdbc);
        assertThatThrownBy(() -> service.set(auth,17L,true)).hasMessageContaining("403");
        verifyNoInteractions(jdbc,features);
    }
    @Test void ownerIsAuthorizedWithoutOptInConfigurationOrGrantRows() {
        when(accounts.resolve(any())).thenReturn(context(false,10L));
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment(),jdbc);
        assertThat(policy.authorize(Product.builder().shopId(10L).build(),new BigDecimal("10000")).getUserId()).isEqualTo(7L);
        var access=policy.inspect(null);
        assertThat(access.owner()).isTrue(); assertThat(access.allowed()).isTrue(); assertThat(access.source()).isEqualTo("OWNER");
        verifyNoInteractions(jdbc);
    }
    @Test void explicitShopKillSwitchIsRetainedForOwners() {
        when(accounts.resolve(any())).thenReturn(context(false,10L));
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment().withProperty("pos.receipts.shops.10.price-override.enabled","false"),jdbc);
        assertThatThrownBy(()->policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN))
                .isInstanceOfSatisfying(ReceiptPricingException.class,e -> assertThat(e.getPermissionReason()).isEqualTo("SHOP_DISABLED"));
    }
    @Test void persistedStaffGrantWorksWithoutOptInAndRevocationIsImmediate() {
        when(accounts.resolve(any())).thenReturn(context(true,10L));
        when(jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and staff_id=?",Boolean.class,10L,17L))
                .thenReturn(List.of(true),List.of(false));
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment(),jdbc);
        assertThat(policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN).getStaffId()).isEqualTo(17L);
        assertThatThrownBy(()->policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN))
                .isInstanceOfSatisfying(ReceiptPricingException.class,e -> assertThat(e.getPermissionReason()).isEqualTo("PERMISSION_REVOKED"));
    }
    @Test void cashierUserNeedsItsOwnTypedGrantAndOwnerCanManageIt() {
        var owner=context(false,10L);
        var cashier=new AccountContextService.Context(owner.principal(),owner.shop(),"cashier","Cashier","CASHIER");
        when(accounts.resolve(any())).thenReturn(cashier);
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment(),jdbc);
        assertThatThrownBy(()->policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN)).hasMessageContaining("ACCOUNT_GRANT_REQUIRED");
        when(jdbc.queryForList("select allowed from pos_price_override_permissions where shop_id=? and user_id=?",Boolean.class,10L,7L)).thenReturn(List.of(true));
        assertThat(policy.authorize(Product.builder().shopId(10L).build(),BigDecimal.TEN).getUserId()).isEqualTo(7L);
        when(accounts.requireOwner(any())).thenReturn(owner);
        when(jdbc.queryForList("select id from users where id=? and shop_id=? and roles='CASHIER' for update",7L,10L)).thenReturn(List.of(Map.of("id",7L)));
        permissions.setUser(null,7L,true); verify(jdbc).update(anyString(),eq(10L),eq(7L),eq(true),eq(7L));
        permissions.setUser(null,7L,false); verify(jdbc).update(anyString(),eq(10L),eq(7L),eq(false),eq(7L));
        assertThatThrownBy(()->permissions.setUser(null,99L,true)).hasMessageContaining("not found in this shop");
    }
    @Test void ownPermissionEndpointCannotInspectAnotherAccount() throws Exception {
        when(accounts.resolve(any())).thenReturn(context(true,10L));
        var policy=new PosPriceOverridePolicy(accounts,new MockEnvironment(),jdbc);
        var controller=new com.binhlaig.pos.receipt.controller.PosPriceOverridePermissionController(permissions,policy);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.binhlaig.pos.common.GlobalExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/pos/price-override-permissions/me").param("shopId","11").param("accountId","7"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.shopId").value(10))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.accountId").value(17))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.allowed").value(false))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reason").value("ACCOUNT_GRANT_REQUIRED"));
    }
}
