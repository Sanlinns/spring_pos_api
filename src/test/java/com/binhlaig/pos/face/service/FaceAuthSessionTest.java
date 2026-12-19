package com.binhlaig.pos.face.service;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.admin.dto.EffectiveLimitsResponse;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.shopfeature.ShopFeatureRepository;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.storage.FileStorageService;
import com.binhlaig.pos.user.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.time.OffsetDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Session issuance boundary with existing collaborators mocked; never bypasses a real PAD provider. */
class FaceAuthSessionTest {
    UserRepository users=mock(UserRepository.class);
    StaffRepository staff=mock(StaffRepository.class);
    JwtService jwt=mock(JwtService.class);
    PlanLimitService plans=mock(PlanLimitService.class);
    ShopFeatureRepository features=mock(ShopFeatureRepository.class);
    SessionService sessions=mock(SessionService.class);
    AuthService auth=new AuthService(users,staff,mock(PasswordEncoder.class),jwt,mock(AuthenticationManager.class),
            mock(FileStorageService.class),plans,mock(ShopRepository.class),features,sessions);

    @ParameterizedTest @CsvSource({"ADMIN,STAFF","SUPER_ADMIN,STAFF","CASHIER,CASHIER","MANAGER,STAFF_MANAGER"})
    void redeemedStaffNeverReceivesOwnerTokenOrResponseRole(String storedRole,String responseRole) {
        var member=Staff.builder().id(2L).staffId(1002L).shopId(10L).shopCode("SHOP10").fullName("Synthetic staff").role(storedRole).build();
        var owner=User.builder().id(1L).shopId(10L).username("owner").role(Role.ADMIN).build();
        when(staff.findByIdAndShopId(2L,10L)).thenReturn(Optional.of(member));when(users.findFirstByShopId(10L)).thenReturn(Optional.of(owner));
        when(plans.findShop(10L)).thenReturn(Shop.builder().id(10L).shopCode("SHOP10").status(ShopStatus.ACTIVE).build());
        when(plans.getCurrentPlan(10L)).thenReturn(SubscriptionPlan.builder().build());
        when(plans.getEffectiveLimits(10L)).thenReturn(new EffectiveLimitsResponse(1,1,1,1,1,1));
        var session=new SessionStore.Session(UUID.randomUUID(),"STAFF",2L,10L,"device","Till","hash",OffsetDateTime.now().plusHours(1),
                null,null,null,OffsetDateTime.now(),null,null,null,null,null,null,null,null,null,null,null,null,null,null);
        when(sessions.create("STAFF",2L,10L,"device","Till",ClientMetadata.EMPTY)).thenReturn(new SessionService.Issued(session,"synthetic-refresh"));
        when(jwt.generateStaffToken(member,owner,session.id().toString())).thenReturn("synthetic-staff-jwt");
        var result=auth.staffSessionAfterFaceGrant(2,10,"device","Till",ClientMetadata.EMPTY);
        assertThat(result.response().getRole()).isEqualTo(responseRole);
        assertThat(result.response().getToken()).isEqualTo("synthetic-staff-jwt");
        verify(jwt).generateStaffToken(member,owner,session.id().toString());verify(jwt,never()).generateToken(any(),anyString());
        verify(sessions).create("STAFF",2L,10L,"device","Till",ClientMetadata.EMPTY);
    }
    @Test void staleInactiveMembershipCannotIssueSession() {
        when(staff.findByIdAndShopId(2L,10L)).thenReturn(Optional.of(Staff.builder().id(2L).shopId(10L).status("inactive").build()));
        assertThatThrownBy(()->auth.staffSessionAfterFaceGrant(2,10,"device","Till",ClientMetadata.EMPTY))
                .isInstanceOf(com.binhlaig.pos.face.exception.FaceException.class);
        verify(sessions,never()).create(anyString(),anyLong(),anyLong(),anyString(),anyString(),any());
    }
}
