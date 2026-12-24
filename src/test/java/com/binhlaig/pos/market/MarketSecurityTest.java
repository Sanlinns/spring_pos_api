package com.binhlaig.pos.market;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.market.config.MarketSettings;
import com.binhlaig.pos.market.security.*;
import com.binhlaig.pos.market.shop.*;
import com.binhlaig.pos.market.customer.*;
import com.binhlaig.pos.market.merchant.*;
import com.binhlaig.pos.market.catalog.dto.MarketPage;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers={MarketShopController.class,MarketCustomerController.class,MarketMerchantController.class},
    properties={"MARKET_ENABLED=true","MARKET_BRIDGE_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.jwt.secret=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="})
@Import({SecurityConfig.class,JwtService.class,JwtAuthFilter.class,MarketSecurityConfig.class,MarketTokenVerifier.class,MarketSettings.class})
class MarketSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean MarketShopService shopService;
    @MockitoBean MarketCustomerService customers;
    @MockitoBean MarketMerchantService merchants;
    @MockitoSpyBean JwtService jwt;
    @MockitoSpyBean MarketSettings settings;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;
    String token(String scope) {
        return Jwts.builder().setIssuer("binhlaig-market-auth").setAudience("binhlaig-market-api")
            .setSubject(scope.equals("catalog")?"market-catalog":"better-auth-user").claim("scope",scope)
            .claim("email","customer@example.com").claim("name","Customer").claim("email_verified",true)
            .setIssuedAt(Date.from(Instant.now().minusSeconds(1))).setExpiration(Date.from(Instant.now().plusSeconds(40)))
            .signWith(Keys.hmacShaKeyFor(new byte[32]),SignatureAlgorithm.HS256).compact();
    }
    @Test void bridgeRoutesNeverReachPosVerifierIncludingGlobalServletRegistration() throws Exception {
        when(shopService.list("",0,24)).thenReturn(MarketPage.of(List.of(),0,24,0));
        mvc.perform(get("/api/market/shops").header("Authorization","Bearer "+token("catalog")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        when(customers.sync(any())).thenReturn(new MarketCustomer("1","Customer","customer@example.com"));
        mvc.perform(post("/api/market/customer/me").header("Authorization","Bearer "+token("customer")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("1"));
        verifyNoInteractions(jwt);
    }
    @Test void wrongScopesMissingAndInvalidAssertionsRejected() throws Exception {
        mvc.perform(post("/api/market/customer/me").header("Authorization","Bearer "+token("catalog"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/market/shops").header("Authorization","Bearer "+token("customer"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/market/shops").header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/market/shops")).andExpect(status().isUnauthorized());
        verifyNoInteractions(shopService,customers,merchants,jwt);
    }
    @Test void marketTokensCannotAuthenticateMerchantOrPos() throws Exception {
        // Actual POS signature validation rejects the independent bridge key.
        for(String scope:List.of("customer","catalog")) {
            mvc.perform(get("/api/market/merchant/store").header("Authorization","Bearer "+token(scope))).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/products").header("Authorization","Bearer "+token(scope))).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(merchants);
    }
    @Test void posTokenCannotAuthenticateBridgeAndCatalogIsReadOnly() throws Exception {
        mvc.perform(get("/api/market/shops").header("Authorization","Bearer pos-token")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/market/shops").header("Authorization","Bearer "+token("catalog"))).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(jwt,shopService);
    }
    @Test void realPosJwtStillAuthenticatesOwnerAndRevokedSessionIsRejected() throws Exception {
        var owner=com.binhlaig.pos.user.User.builder().id(7L).username("owner").shopId(10L).shopCode("A").role(Role.ADMIN).build();
        String access=jwt.generateToken(owner,UUID.randomUUID().toString());
        when(users.findById(7L)).thenReturn(Optional.of(owner));
        when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).status(ShopStatus.ACTIVE).timezone("Asia/Yangon").build()));
        when(sessions.validAccess(access,"USER",7L,10L)).thenReturn(true);
        mvc.perform(get("/api/market/merchant/store").header("Authorization","Bearer "+access)).andExpect(status().isOk());
        verify(merchants).get(argThat(a->a.getPrincipal() instanceof AccountPrincipal p && p.shopId().equals(10L)));
        when(sessions.validAccess(access,"USER",7L,10L)).thenReturn(false);
        mvc.perform(get("/api/market/merchant/store").header("Authorization","Bearer "+access)).andExpect(status().isUnauthorized());
        verifyNoMoreInteractions(merchants);
    }
    @Test void posCashierCannotManageStore() throws Exception {
        var cashier=com.binhlaig.pos.user.User.builder().id(7L).username("cashier").shopId(10L).shopCode("A").role(Role.CASHIER).build();
        String access=jwt.generateToken(cashier,UUID.randomUUID().toString());
        when(users.findById(7L)).thenReturn(Optional.of(cashier));
        when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).status(ShopStatus.ACTIVE).timezone("Asia/Yangon").build()));
        when(sessions.validAccess(access,"USER",7L,10L)).thenReturn(true);
        mvc.perform(get("/api/market/merchant/store").header("Authorization","Bearer "+access))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(merchants);
    }
    @Test void unavailableMarketFailsClosedBeforeAuthentication() throws Exception {
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE))
            .when(settings).requireAvailable();
        mvc.perform(get("/api/market/shops").header("Authorization","Bearer "+token("catalog")))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MARKET_UNAVAILABLE"));
        verifyNoInteractions(jwt,shopService);
    }
}
