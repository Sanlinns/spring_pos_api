package com.binhlaig.pos.modules.purchase;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.modules.supplier.*;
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
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({PurchaseController.class,SupplierController.class})
@Import({SecurityConfig.class,JwtAuthFilter.class})
class PurchaseSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean PurchaseService service;
    @MockitoBean PurchaseReportService reports;
    @MockitoBean SupplierService suppliers;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;
    @ParameterizedTest @ValueSource(strings={"/api/purchases","/api/suppliers","/api/purchases/summary","/api/purchases/1/payments"})
    void anonymousGetsJson401(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(service,reports,suppliers);
    }
    @ParameterizedTest @ValueSource(strings={"CASHIER","STAFF","MANAGER","SUPER_ADMIN"})
    void unprivilegedRolesCannotReadOrManage(String role) throws Exception {
        mvc.perform(get("/api/purchases/1").with(user("staff").roles(role))).andExpect(status().isForbidden());
        mvc.perform(get("/api/suppliers").with(user("staff").roles(role))).andExpect(status().isForbidden());
        mvc.perform(post("/api/purchases/1/confirm").with(user("staff").roles(role)).contentType("application/json").content("""
            {"requestId":"550e8400-e29b-41d4-a716-446655440001","version":0,"expectedGrandTotal":1000}
            """)).andExpect(status().isForbidden());
        verifyNoInteractions(service,reports,suppliers);
    }
    @Test void invalidContractReturnsJson400AndDoesNotCallService() throws Exception {
        mvc.perform(post("/api/purchases").with(user("owner").roles("ADMIN")).contentType("application/json").content("""
            {"requestId":"test","items":[],"expectedGrandTotal":1000}
            """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
        mvc.perform(get("/api/purchases?status=INVALID").with(user("owner").roles("ADMIN")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(service,reports,suppliers);
    }
    @Test void businessConflictHasStableCodeAndDatabaseFailuresAreSanitized() throws Exception {
        when(service.get(any(),eq(1L))).thenThrow(PurchaseException.conflict("INVENTORY_COST_UNKNOWN","Review opening cost"));
        mvc.perform(get("/api/purchases/1").with(user("owner").roles("ADMIN"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVENTORY_COST_UNKNOWN"));
        when(service.get(any(),eq(2L))).thenThrow(new org.springframework.dao.DataIntegrityViolationException("sensitive SQL"));
        mvc.perform(get("/api/purchases/2").with(user("owner").roles("ADMIN"))).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Unexpected purchase operation failure"));
    }
}
