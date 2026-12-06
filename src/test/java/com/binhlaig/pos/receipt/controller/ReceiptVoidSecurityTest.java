package com.binhlaig.pos.receipt.controller;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.receipt.dto.ReceiptListResponse;
import com.binhlaig.pos.receipt.service.PosReceiptService;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PosReceiptController.class)
@Import({SecurityConfig.class,JwtAuthFilter.class})
class ReceiptVoidSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean PosReceiptService service;
    @MockitoBean AccountContextService accounts;
    @MockitoBean ShopFeatureService features;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;
    AccountContextService.Context context(String role) {
        return new AccountContextService.Context(new AccountPrincipal(AccountPrincipal.AccountType.USER,7L,10L,UUID.randomUUID()),
                Shop.builder().id(10L).shopCode("TEST").build(),"owner","Owner",role);
    }
    @ParameterizedTest @ValueSource(strings={"ADMIN","OWNER"})
    void authorizedDeleteRequiresFeatureAndUsesServerAccountShop(String role) throws Exception {
        when(accounts.resolve(any())).thenReturn(context(role));
        when(service.voidReceipt(eq("POS-00128"),any())).thenReturn(ReceiptListResponse.builder()
                .id(128L).receiptNo("POS-00128").status("VOIDED").build());
        mvc.perform(delete("/api/pos/receipts/POS-00128").with(user("owner").roles(role)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("VOIDED"));
        verify(features).requireFeature(10L,"TEST",FeatureKey.RECEIPTS);
        verify(service).voidReceipt(eq("POS-00128"),argThat(a->a.getShopId().equals(10L) && a.getUserId().equals(7L)));
    }
    @Test void staffForbiddenByRealMethodSecurity() throws Exception {
        mvc.perform(delete("/api/pos/receipts/POS-00128").with(user("staff").roles("STAFF")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service,accounts,features);
    }
    @Test void anonymousRejected() throws Exception {
        mvc.perform(delete("/api/pos/receipts/POS-00128")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service,accounts,features);
    }
    @Test void disabledReceiptsFeatureRejected() throws Exception {
        when(accounts.resolve(any())).thenReturn(context("ADMIN"));
        doThrow(new FeatureDisabledException()).when(features).requireFeature(10L,"TEST",FeatureKey.RECEIPTS);
        mvc.perform(delete("/api/pos/receipts/POS-00128").with(user("owner").roles("ADMIN")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        verifyNoInteractions(service);
    }
    @Test void misleadingAdminAuthorityCannotOverrideResolvedStaffRole() throws Exception {
        when(accounts.resolve(any())).thenReturn(context("STAFF"));
        mvc.perform(delete("/api/pos/receipts/POS-00128").with(user("staff").roles("ADMIN")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("RECEIPT_VOID_FORBIDDEN"));
        verifyNoInteractions(service);
    }
    @Test void conflictReturnsFrontendCompatibleSafeError() throws Exception {
        when(accounts.resolve(any())).thenReturn(context("ADMIN"));
        when(service.voidReceipt(any(),any())).thenThrow(new com.binhlaig.pos.receipt.service.ReceiptVoidException(
                org.springframework.http.HttpStatus.CONFLICT,"STOCK_REVERSAL_FAILED","Unable to restore product stock"));
        mvc.perform(delete("/api/pos/receipts/POS-00128").with(user("owner").roles("ADMIN")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("STOCK_REVERSAL_FAILED"))
                .andExpect(jsonPath("$.message").value("Unable to restore product stock"));
    }
}
