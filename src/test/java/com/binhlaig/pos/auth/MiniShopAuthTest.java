package com.binhlaig.pos.auth;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.admin.dto.EffectiveLimitsResponse;
import com.binhlaig.pos.auth.dto.*;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.shopfeature.*;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.storage.FileStorageService;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MiniShopAuthTest {
    UserRepository users=mock(UserRepository.class);
    ShopRepository shops=mock(ShopRepository.class);
    StaffRepository staff=mock(StaffRepository.class);
    PasswordEncoder encoder=mock(PasswordEncoder.class);
    PlanLimitService plans=mock(PlanLimitService.class);
    SessionService sessions=mock(SessionService.class);
    JwtService jwt=new JwtService(Base64.getEncoder().encodeToString(new byte[32]),900000);
    ShopFeatureRepository features=mock(ShopFeatureRepository.class);
    AuthService service=new AuthService(users,staff,encoder,jwt,mock(AuthenticationManager.class),mock(FileStorageService.class),plans,shops,features,sessions);
    User owner=User.builder().id(1L).username("admin").password("encoded").role(Role.ADMIN).shopId(10L).shopCode("SHOP001").businessType(BusinessType.MINI_SHOP).build();
    @BeforeEach void setup() {
        jwt.validateSecret();
        when(shops.findMaxId()).thenReturn(0L);
        when(shops.save(any())).thenAnswer(i->i.getArgument(0));
        when(encoder.encode("password123")).thenReturn("encoded");
        when(encoder.matches("password123","encoded")).thenReturn(true);
        when(users.findByUsername("admin")).thenReturn(Optional.of(owner));
        when(users.findById(1L)).thenReturn(Optional.of(owner));
        when(users.findFirstByShopId(10L)).thenReturn(Optional.of(owner));
        when(plans.findShop(10L)).thenReturn(Shop.builder().id(10L).shopCode("SHOP001").businessType("MINI_SHOP").status(ShopStatus.ACTIVE).build());
        when(plans.getCurrentPlan(10L)).thenReturn(SubscriptionPlan.builder().allowRestaurant(true).allowKitchen(true).allowTableOrder(true).build());
        when(plans.getEffectiveLimits(10L)).thenReturn(new EffectiveLimitsResponse(1,1,1,1,1,1));
        when(features.findByShopId(10L)).thenReturn(Optional.of(ShopFeature.builder().allowRestaurant(true).allowKitchen(true).allowTableOrder(true).build()));
        when(sessions.create(eq("USER"),eq(1L),eq(10L),any(),any(),any(),any())).thenReturn(issued("USER",1L));
        when(sessions.refresh(eq("refresh"),any(),any())).thenReturn(issued("USER",1L));
    }
    SessionService.Issued issued(String type,long account) {
        return new SessionService.Issued(new SessionStore.Session(UUID.randomUUID(),type,account,10L,"device","Till","hash",OffsetDateTime.now().plusDays(1),null,null,null,OffsetDateTime.now(),null,null,null,null,null,null,null,null,null,null,null,null,null,null),"refresh");
    }
    @ParameterizedTest @EnumSource(BusinessType.class)
    void registrationKeepsShopAndUserConsistentForEveryType(BusinessType type) throws Exception {
        var result=service.registerMultipart(new RegisterMultipartRequest("new-owner","password123","owner@example.com",null,"Mini Shop","Yangon",type),null);
        assertThat(result.getBusinessType()).isEqualTo(type.name());
        verify(shops).save(argThat(shop->type.name().equals(shop.getBusinessType())));
        verify(users).saveAndFlush(argThat(user->user.getBusinessType()==type));
    }
    @Test void omittedTypeStillDefaultsToSupermarket() throws Exception {
        var result=service.registerMultipart(new RegisterMultipartRequest("new-owner","password123","owner@example.com",null,"Shop","Yangon",null),null);
        assertThat(result.getBusinessType()).isEqualTo("SUPERMARKET");
    }
    @Test void sharedHttpLoginReturnsMiniShopIdentityAndJwt() throws Exception {
        var metadata=mock(ClientMetadataResolver.class);when(metadata.resolve(any())).thenReturn(ClientMetadata.EMPTY);
        var controller=new AuthController(service,metadata,mock(PasswordResetService.class),mock(SessionCookies.class),sessions);
        MockMvc mvc=MockMvcBuilders.standaloneSetup(controller).build();
        var result=mvc.perform(post("/api/auth/login").header("X-Device-ID","device").header("X-Device-Name","Till")
          .contentType("application/json").content("{\"username\":\"admin\",\"password\":\"password123\",\"shopCode\":\"SHOP001\"}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.businessType").value("MINI_SHOP"))
          .andExpect(jsonPath("$.shopId").value(10)).andExpect(jsonPath("$.shopCode").value("SHOP001"))
          .andExpect(jsonPath("$.username").value("admin")).andExpect(jsonPath("$.token").isString()).andReturn();
        var token=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString()).path("token").asText();
        assertThat(jwt.extractBusinessType(token)).isEqualTo("MINI_SHOP");
        assertThat(service.refresh("refresh").response().getBusinessType()).isEqualTo("MINI_SHOP");
    }
    @Test void staffLoginAndRefreshKeepTypeAndExcludeRestaurantFeatures() {
        var employee=Staff.builder().id(2L).staffId(100L).shopId(10L).shopCode("SHOP001").password("encoded").role("CASHIER").fullName("Cashier").build();
        when(staff.findByShopCodeAndStaffId("SHOP001",100L)).thenReturn(Optional.of(employee));
        when(staff.findById(2L)).thenReturn(Optional.of(employee));
        when(sessions.create(eq("STAFF"),eq(2L),eq(10L),any(),any(),any(),any())).thenReturn(issued("STAFF",2L));
        when(sessions.refresh(eq("staff-refresh"),any(),any())).thenReturn(issued("STAFF",2L));
        var request=new StaffLoginRequest();request.setStaffId(100L);request.setShopCode("SHOP001");request.setPassword("password123");
        for(var response:List.of(service.staffLogin(request,"device","Till").response(),service.refresh("staff-refresh").response(),
             service.login(new LoginRequest("admin","password123","SHOP001"),"device","Till").response())) {
            assertThat(response.getBusinessType()).isEqualTo("MINI_SHOP");
            assertThat(jwt.extractBusinessType(response.getToken())).isEqualTo("MINI_SHOP");
            assertThat(response.getFeatures().getAllowRestaurant()).isFalse();
            assertThat(response.getFeatures().getAllowKitchen()).isFalse();
            assertThat(response.getFeatures().getAllowTableOrder()).isFalse();
        }
    }
}
