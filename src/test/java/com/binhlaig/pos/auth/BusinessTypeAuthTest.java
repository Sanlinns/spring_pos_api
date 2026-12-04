package com.binhlaig.pos.auth;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.admin.dto.EffectiveLimitsResponse;
import com.binhlaig.pos.auth.dto.LoginRequest;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.shopfeature.ShopFeatureRepository;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.storage.FileStorageService;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class BusinessTypeAuthTest {
    @ParameterizedTest @EnumSource(BusinessType.class)
    void loginRefreshAndJwtPreserveEveryType(BusinessType type) {
        UserRepository users = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        SessionService sessions = mock(SessionService.class);
        PlanLimitService plans = mock(PlanLimitService.class);
        JwtService jwt = new JwtService(Base64.getEncoder().encodeToString(new byte[32]), 900000);
        jwt.validateSecret();
        User user = User.builder().id(1L).username("owner").password("encoded").role(Role.ADMIN)
                .shopId(10L).shopCode("SHOP").businessType(type).build();
        Shop shop = Shop.builder().id(10L).businessType(type.name()).status(ShopStatus.ACTIVE).build();
        when(users.findByUsername("owner")).thenReturn(Optional.of(user));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(encoder.matches("test-password", "encoded")).thenReturn(true);
        when(plans.findShop(10L)).thenReturn(shop);
        when(plans.getCurrentPlan(10L)).thenReturn(SubscriptionPlan.builder().build());
        when(plans.getEffectiveLimits(10L)).thenReturn(new EffectiveLimitsResponse(1,1,1,1,1,1));
        SessionStore.Session session = new SessionStore.Session(UUID.randomUUID(), "USER", 1L, 10L,
                "device", "Browser", "hash", OffsetDateTime.now().plusHours(1),
                null, null, null, OffsetDateTime.now(), null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);
        SessionService.Issued issued = new SessionService.Issued(session,"test-refresh");
        when(sessions.create(eq("USER"), eq(1L), eq(10L), any(), any(), any(), any())).thenReturn(issued);
        when(sessions.refresh(eq("test-refresh"), any(), any())).thenReturn(issued);
        StaffRepository staffRepository = mock(StaffRepository.class);
        AuthService auth = new AuthService(users, staffRepository, encoder, jwt,
                mock(AuthenticationManager.class), mock(FileStorageService.class), plans,
                mock(ShopRepository.class), mock(ShopFeatureRepository.class), sessions);
        var login = auth.login(new LoginRequest("owner", "test-password", "SHOP"), "device", "Browser");
        assertThat(login.response().getBusinessType()).isEqualTo(type.name());
        assertThat(jwt.extractBusinessType(login.response().getToken())).isEqualTo(type.name());
        var refreshed = auth.refresh("test-refresh");
        assertThat(refreshed.response().getBusinessType()).isEqualTo(type.name());
        assertThat(jwt.extractBusinessType(refreshed.response().getToken())).isEqualTo(type.name());
        var employee = com.binhlaig.pos.staff.entity.Staff.builder().id(2L).staffId(100L)
                .shopId(10L).shopCode("SHOP").fullName("Employee").role("CASHIER").build();
        when(staffRepository.findById(2L)).thenReturn(Optional.of(employee));
        when(users.findFirstByShopId(10L)).thenReturn(Optional.of(user));
        var staffSession = new SessionStore.Session(UUID.randomUUID(), "STAFF", 2L, 10L,
                "device", "Till", "hash", OffsetDateTime.now().plusHours(1),
                null, null, null, OffsetDateTime.now(), null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);
        when(sessions.refresh(eq("staff-refresh"), any(), any())).thenReturn(new SessionService.Issued(staffSession,"next"));
        var staffResponse = auth.refresh("staff-refresh").response();
        assertThat(staffResponse.getBusinessType()).isEqualTo(type.name());
        assertThat(jwt.extractBusinessType(staffResponse.getToken())).isEqualTo(type.name());
        // An issued JWT is immutable; refresh reads the current database type.
        user.setBusinessType(BusinessType.FACTORY);
        assertThat(auth.refresh("test-refresh").response().getBusinessType()).isEqualTo("FACTORY");
        assertThat(jwt.extractBusinessType(login.response().getToken())).isEqualTo(type.name());
    }
}


