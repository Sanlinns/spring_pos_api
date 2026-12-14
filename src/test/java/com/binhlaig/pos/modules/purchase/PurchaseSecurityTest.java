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
    @ParameterizedTest @ValueSource(strings={
            "{\"name\":\"Supplier Name\",\"supplierCode\":\"qqqw1112\"}",
            "{\"name\":\"Supplier Name\",\"supplierCode\":\"qqqw1112\",\"phone\":null,\"address\":null}",
            "{\"name\":\"Supplier Name\",\"supplierCode\":\"qqqw1112\",\"status\":null}"})
    void supplierCreationDefaultsStatusWithoutRequiringOptionalFields(String body) throws Exception {
        when(suppliers.create(any(),any())).thenReturn(new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"id\":1,\"status\":\"ACTIVE\"}"));
        mvc.perform(post("/api/suppliers").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"));
        verify(suppliers).create(any(),argThat(r->r.status()==SupplierService.Status.ACTIVE
                && r.supplierCode().equals("qqqw1112") && r.name().equals("Supplier Name")
                && r.phone()==null && r.address()==null));
    }
    @Test void supplierCreationAcceptsAllOptionalFieldsAndExplicitInactiveStatus() throws Exception {
        mvc.perform(post("/api/suppliers").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content("""
                {"name":"Supplier Name","supplierCode":"qqqw1112","contactName":"Contact",
                 "phone":"09123456789","email":"supplier@example.com","address":"Market",
                 "note":"Delivery contact","status":"INACTIVE","shopId":999}
                """)).andExpect(status().isCreated());
        verify(suppliers).create(any(),argThat(r->r.status()==SupplierService.Status.INACTIVE
                && r.phone().equals("09123456789") && r.address().equals("Market")
                && r.contactName().equals("Contact") && r.email().equals("supplier@example.com")
                && r.note().equals("Delivery contact")));
    }
    @Test void supplierValidationIdentifiesRequiredFieldsAndPreservesUpdateStatusRequirement() throws Exception {
        mvc.perform(post("/api/suppliers").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content("{\"name\":\" \",\"supplierCode\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'name')].message").value(org.hamcrest.Matchers.hasItem("must not be blank")))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'supplierCode')].message").value(org.hamcrest.Matchers.hasItem("must not be blank")));
        mvc.perform(put("/api/suppliers/1").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content("{\"name\":\"Supplier\",\"supplierCode\":\"S1\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("must not be null"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("status"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("must not be null"));
        verifyNoInteractions(suppliers);
    }
    @ParameterizedTest @ValueSource(strings={"{\"name\":\"Supplier\",\"supplierCode\":\"S1\",\"email\":\"invalid\"}",
            "{\"name\":\"Supplier\",\"supplierCode\":\"S1\",\"status\":\"UNKNOWN\"}"})
    void supplierCreationRejectsInvalidEmailOrStatus(String body) throws Exception {
        mvc.perform(post("/api/suppliers").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(suppliers);
    }
    @ParameterizedTest @ValueSource(strings={"/api/purchases","/api/suppliers","/api/purchases/summary","/api/purchases/1/payments"})
    void anonymousGetsJson401(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(service,reports,suppliers);
    }
    @ParameterizedTest @ValueSource(strings={"CASHIER","STAFF","MANAGER","SUPER_ADMIN"})
    void unprivilegedRolesCannotReadOrManage(String role) throws Exception {
        mvc.perform(post("/api/suppliers").with(user("staff").roles(role)).contentType("application/json")
                .content("{\"name\":\"Supplier\",\"supplierCode\":\"S1\"}")).andExpect(status().isForbidden());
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
    @ParameterizedTest @ValueSource(strings={"returns","reverse","refunds"})
    void returnEndpointsRequireOwnerAuthorizationAndValidateBody(String operation) throws Exception {
        mvc.perform(post("/api/purchases/1/"+operation).contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/purchases/1/"+operation).with(user("cashier").roles("CASHIER"))
                .contentType("application/json").content("""
                    {"requestId":"550e8400-e29b-41d4-a716-446655440001","version":0,"reason":"Return",
                     "supplierCreditAmount":1,"items":[{"purchaseItemId":1,"stockQuantity":1}],
                     "expectedCreditAmount":1,"paymentMethod":"CASH","amount":1}
                    """))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/purchases/1/"+operation).with(user("owner").roles("ADMIN"))
                .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors").isArray());
        verifyNoInteractions(service);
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
