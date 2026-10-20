package com.binhlaig.pos.admin;

import com.binhlaig.pos.admin.dto.ChangeBusinessTypeRequest;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminShopController.class)
@Import({SecurityConfig.class, JwtAuthFilter.class})
class BusinessTypeSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean AdminShopService service;
    @MockitoBean com.binhlaig.pos.auth.JwtService jwt;
    @MockitoBean com.binhlaig.pos.user.UserRepository users;
    @MockitoBean com.binhlaig.pos.staff.repository.StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean com.binhlaig.pos.auth.session.SessionService sessions;
    @Test @WithMockUser(roles="SUPER_ADMIN")
    void officialCanRegisterFactory() throws Exception {
        mvc.perform(multipart("/api/admin/shops/register")
                .param("username", "owner").param("email", "owner@example.com")
                .param("password", "test-password").param("shopId", "10")
                .param("shopCode", "SHOP").param("shopName", "Factory")
                .param("address", "Yangon").param("businessType", "FACTORY"))
                .andExpect(status().isOk());
        verify(service).registerShop("owner", "owner@example.com", null, "test-password", "ADMIN",
                10L, "SHOP", "Factory", "Yangon", "FACTORY", ShopRegion.MYANMAR,
                "TRIAL", "TRIAL", 14, null);
    }
    @Test @WithMockUser(roles="SUPER_ADMIN")
    void invalidTypeUsesExistingApiErrorResponse() throws Exception {
        when(service.changeBusinessType(10L, new ChangeBusinessTypeRequest("UNKNOWN")))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid business type: UNKNOWN"));
        mvc.perform(patch("/api/admin/shops/10/business-type").contentType("application/json")
                .content("{\"businessType\":\"UNKNOWN\"}"))
                .andExpect(status().isBadRequest());
    }
    @Test @WithMockUser(roles="SUPER_ADMIN")
    void officialCanChangeType() throws Exception {
        mvc.perform(patch("/api/admin/shops/10/business-type").contentType("application/json")
                .content("{\"businessType\":\"FACTORY\"}")) .andExpect(status().isOk());
        verify(service).changeBusinessType(10L, new ChangeBusinessTypeRequest("FACTORY"));
    }
    @Test @WithMockUser(roles="ADMIN") void ownerCannotChangeType() throws Exception { denied(); }
    @Test @WithMockUser(roles="STAFF") void staffCannotChangeType() throws Exception { denied(); }
    void denied() throws Exception {
        mvc.perform(patch("/api/admin/shops/10/business-type").contentType("application/json")
                .content("{\"businessType\":\"FACTORY\"}")) .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @Test void registrationRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/auth/register")).andExpect(status().isUnauthorized());
    }
    @Test @WithMockUser(roles="ADMIN") void ownerCannotUseLegacyRegistration() throws Exception {
        mvc.perform(post("/api/auth/register")).andExpect(status().isForbidden());
    }
}

