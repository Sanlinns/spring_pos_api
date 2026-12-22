package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.model.FaceModelStatus;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.time.OffsetDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

class FaceSettingsServiceTest {
    FaceAccess access=mock(FaceAccess.class);
    FaceStore store=mock(FaceStore.class);
    FaceAvailability availability=mock(FaceAvailability.class);
    FaceModelService models=mock(FaceModelService.class);
    FaceSettingsService service=new FaceSettingsService(access,store,availability,models);
    AccountPrincipal actor=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());
    UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken(actor,null,List.of());
    @BeforeEach void setup() {
        when(access.actor(auth,true)).thenReturn(actor);
        when(store.settings(10)).thenReturn(new FaceStore.ShopSettings(false,null,0));
        when(store.registrationStats(10)).thenReturn(new FaceStore.RegistrationStats(0,null));
        when(models.readiness()).thenReturn(new FaceModelService.Readiness(false,false,FaceModelStatus.DISABLED,FaceModelStatus.DISABLED,FaceModelStatus.DISABLED));
        when(availability.diagnostics()).thenReturn(disabled());
        when(availability.details()).thenReturn(new FaceAvailability.Details(false,true,null,null,null,
                false,false,false,false,false,false,false,List.of(FACE_AUTH_DISABLED.name())));
    }
    static FaceAvailability.Diagnostics disabled(){return new FaceAvailability.Diagnostics(false,false,false,false,false,false,false,false,FACE_AUTH_DISABLED,"Face authentication is disabled.");}
    @Test void disabledStatusStillSucceedsAndSeparatesConnectivityFromAuthentication() {
        var response=service.status(auth,null);
        assertThat(response.ok()).isTrue();assertThat(response.settingsSupported()).isTrue();
        assertThat(response.enabled()).isFalse();assertThat(response.backendReady()).isFalse();assertThat(response.authenticationReady()).isFalse();
        assertThat(response.registeredCount()).isZero();assertThat(response.updatedAt()).isNull();assertThat(response.code()).isEqualTo("FACE_AUTH_DISABLED");
        verify(store,never()).profile(anyLong(),anyLong());
    }
    @Test void actualStatisticsAndLatestPersistedTimestampAreReturnedWithoutReadingCiphertext() {
        OffsetDateTime registration=OffsetDateTime.parse("2026-12-01T00:00:00Z"),settings=registration.plusHours(1);
        when(store.registrationStats(10)).thenReturn(new FaceStore.RegistrationStats(7,registration));
        when(store.settings(10)).thenReturn(new FaceStore.ShopSettings(false,settings,2));
        assertThat(service.status(auth,null).registeredCount()).isEqualTo(7);
        assertThat(service.status(auth,null).updatedAt()).isEqualTo(settings);
        when(store.registrationStats(10)).thenReturn(new FaceStore.RegistrationStats(7,settings.plusHours(1)));
        assertThat(service.status(auth,null).updatedAt()).isEqualTo(settings.plusHours(1));
        verify(store,never()).profile(anyLong(),anyLong());verify(store,never()).registrationStats(20);
    }
    @Test void storageFailureNeverMasqueradesAsZeroRegistrations() {
        when(store.registrationStats(10)).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private database details"));
        assertThatThrownBy(()->service.status(auth,null)).isInstanceOfSatisfying(FaceException.class,ex->{
            assertThat(ex.getCode()).isEqualTo(FACE_SETTINGS_UNAVAILABLE);assertThat(ex.getReason()).doesNotContain("private");
        });
    }
    @Test void enablingBlockedByRealReadinessCodeDoesNotWriteSettings() {
        doThrow(new FaceException(FACE_LIVENESS_UNAVAILABLE)).when(availability).require(false);
        assertThatThrownBy(()->service.update(auth,true,null)).isInstanceOfSatisfying(FaceException.class,
                ex->assertThat(ex.getCode()).isEqualTo(FACE_LIVENESS_UNAVAILABLE));
        verifyNoInteractions(store);
    }
    @Test void disablingPersistsWithoutRequiringKeysModelsOrPad() {
        var now=OffsetDateTime.parse("2026-12-01T00:00:00Z");
        when(store.updateSettings(actor,false,null)).thenReturn(new FaceStore.ShopSettings(false,now,3));
        var response=service.update(auth,false,null);
        assertThat(response.shopEnabled()).isFalse();assertThat(response.updatedAt()).isEqualTo(now);assertThat(response.version()).isEqualTo(3);
        verify(availability,never()).require(anyBoolean());
    }

    @Test void firstEnrollmentCanEnableShopWithoutVerificationCalibrationOrExistingProfiles() {
        when(store.updateSettings(actor,true,null)).thenReturn(new FaceStore.ShopSettings(true,null,1));
        assertThat(service.update(auth,true,null).shopEnabled()).isTrue();
        verify(availability).require(false);
        verify(availability,never()).require(true);
        verify(store,never()).profile(anyLong(),anyLong());
    }
    @Test void readyBackendStillRequiresPerShopOptIn() {
        when(availability.diagnostics()).thenReturn(new FaceAvailability.Diagnostics(true,true,true,true,true,true,true,true,null,"Backend ready."));
        var disabled=service.status(auth,null);assertThat(disabled.backendReady()).isTrue();assertThat(disabled.authenticationReady()).isFalse();
        assertThat(disabled.code()).isEqualTo("FACE_SHOP_DISABLED");
        when(store.settings(10)).thenReturn(new FaceStore.ShopSettings(true,null,1));
        assertThat(service.status(auth,null).authenticationReady()).isTrue();
        assertThat(service.settings(auth).enabled()).isTrue();
    }
    @Test void staffStatusPreservesLegacyFieldsAndValidatesShopMembership() {
        var now=OffsetDateTime.parse("2026-12-01T00:00:00Z");when(store.profileStatus(10,2)).thenReturn(new FaceStore.ProfileStatus(true,now));
        var response=service.status(auth,2L);assertThat(response.registered()).isTrue();assertThat(response.registeredAt()).isEqualTo(now);
        verify(access).target(actor,2,true,false);verify(store,never()).profile(anyLong(),anyLong());
    }
}
