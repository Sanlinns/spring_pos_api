package com.binhlaig.pos.modules.productmaster;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.modules.productcategory.*;
import com.binhlaig.pos.modules.productcategory.dto.*;
import com.binhlaig.pos.modules.productmaster.dto.*;
import com.binhlaig.pos.modules.product.ProductType;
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

@WebMvcTest({ProductCategoryController.class,ProductMasterController.class}) @Import({SecurityConfig.class,JwtAuthFilter.class})
class CatalogApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean ProductCategoryService categories;
    @MockitoBean ProductMasterService masters;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;
    @ParameterizedTest @ValueSource(strings={"/api/product-categories","/api/product-masters"})
    void anonymousRequestsAreJson401AndCashiersCannotManageOrReadCatalog(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get(path).with(user("cashier").roles("CASHIER"))).andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("staff").roles("STAFF"))).andExpect(status().isForbidden());
        verifyNoInteractions(categories,masters);
    }
    @Test void categoryCreateAndUpdateBodiesHaveFieldLevelValidation() throws Exception {
        mvc.perform(post("/api/product-categories").with(user("owner").roles("ADMIN")).contentType("application/json").content("{\"code\":\" \",\"name\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors").isArray());
        when(categories.create(any(),any())).thenReturn(new ProductCategoryResponse(1L,10L,"VEGETABLE","ဟင်းသီးဟင်းရွက်",null,true,java.time.Instant.EPOCH,java.time.Instant.EPOCH,1L));
        mvc.perform(post("/api/product-categories").with(user("owner").roles("ADMIN")).contentType("application/json").content("{\"code\":\"VEGETABLE\",\"name\":\"ဟင်းသီးဟင်းရွက်\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("VEGETABLE"));
        verify(categories).create(any(),argThat(r->r.active()==null && r.name().equals("ဟင်းသီးဟင်းရွက်")));
    }
    @Test void masterMultipartWithoutImageBindsAndRequiresVersionOnUpdate() throws Exception {
        when(masters.create(any(),any())).thenReturn(new ProductMasterResponse(12L,10L,"ကြက်သွန်နီ","ပိဿာ",1L,"VEGETABLE","Vegetables",ProductType.OTHER,null,null,true,0L,java.time.Instant.EPOCH,java.time.Instant.EPOCH));
        mvc.perform(multipart("/api/product-masters").with(user("owner").roles("ADMIN"))
                .param("productName","ကြက်သွန်နီ").param("categoryId","1").param("unit","ပိဿာ"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.imagePath").isEmpty());
        verify(masters).create(any(),argThat(r->r.image()==null && r.productType()==null && r.categoryId()==1));
        mvc.perform(multipart(org.springframework.http.HttpMethod.PUT,"/api/product-masters/12").with(user("owner").roles("ADMIN"))
                .param("productName","ကြက်သွန်နီ").param("categoryId","1").param("unit","ပိဿာ"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors[0].field").value("version"));
        mvc.perform(multipart("/api/product-masters").with(user("owner").roles("ADMIN"))
                .param("productName","Onions").param("categoryId","1").param("unit","viss").param("productType","invalid-secret-value"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors[0].field").value("productType"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Invalid value"));
    }
    @Test void defaultPaginationAndActiveFiltersArePassedToServices() throws Exception {
        when(categories.list(any(),anyInt(),anyInt(),anyString(),any())).thenReturn(org.springframework.data.domain.Page.empty());
        when(masters.list(any(),anyInt(),anyInt(),anyString(),any(),any())).thenReturn(org.springframework.data.domain.Page.empty());
        mvc.perform(get("/api/product-categories").with(user("owner").roles("ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.content").isArray());
        mvc.perform(get("/api/product-masters").with(user("owner").roles("ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        verify(categories).list(any(),eq(0),eq(20),eq(""),eq(true)); verify(masters).list(any(),eq(0),eq(20),eq(""),isNull(),eq(true));
    }
    @Test void masterUploadsRejectJsonWithAClientErrorInsteadOfAServerError() throws Exception {
        mvc.perform(post("/api/product-masters").with(user("owner").roles("ADMIN"))
                .contentType("application/json").content("{\"productName\":\"Onions\",\"categoryId\":1,\"unit\":\"viss\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Unsupported request content type"));
        verifyNoInteractions(masters);
    }
    @Test void catalogErrorsRetainEnvelopeAndSanitizeDatabaseDetails() throws Exception {
        when(masters.get(any(),eq(1L))).thenThrow(CatalogException.missing("PRODUCT_MASTER_NOT_FOUND","Product master not found in this shop"));
        mvc.perform(get("/api/product-masters/1").with(user("owner").roles("ADMIN"))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_MASTER_NOT_FOUND"));
        when(masters.get(any(),eq(2L))).thenThrow(new org.springframework.dao.DataIntegrityViolationException("secret SQL /private/file"));
        mvc.perform(get("/api/product-masters/2").with(user("owner").roles("ADMIN"))).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.message").value("Unexpected catalog operation failure"));
    }
}
