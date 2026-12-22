package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.validation.FaceImageValidator;
import com.binhlaig.pos.staff.entity.Staff;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.awt.image.BufferedImage;
import java.time.OffsetDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** Mocked biometric providers ONLY: these tests verify orchestration, never real face accuracy/PAD. */
class FaceWorkflowTest {
    FaceProperties properties=new FaceProperties();
    FaceModelService models=mock(FaceModelService.class);
    FaceAvailability availability=mock(FaceAvailability.class);
    FaceAccess access=mock(FaceAccess.class);
    FaceStore store=mock(FaceStore.class);
    FaceTemplateCipher cipher=mock(FaceTemplateCipher.class);
    FaceImageValidator images=mock(FaceImageValidator.class);
    FaceDetectionService detection=mock(FaceDetectionService.class);
    FaceEmbeddingService embeddings=mock(FaceEmbeddingService.class);
    FaceLivenessService liveness=mock(FaceLivenessService.class);
    FaceSettingsService settings=mock(FaceSettingsService.class);
    AccountPrincipal actor=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());
    UsernamePasswordAuthenticationToken auth=new UsernamePasswordAuthenticationToken(actor,null,List.of());
    MockMultipartFile upload=new MockMultipartFile("image",new byte[]{1});
    String token=FaceTokens.create();
    UUID profileId=UUID.randomUUID();
    FaceWorkflow workflow=new FaceWorkflow(properties,models,availability,access,store,cipher,images,detection,embeddings,liveness,settings);
    float[] vector(){float[] values=new float[128];values[0]=1;return values;}
    @BeforeEach void setup() {
        properties.setAuthEnabled(true);properties.setVerificationThreshold(.8);
        when(access.actor(eq(auth),anyBoolean())).thenReturn(actor);
        when(access.target(eq(actor),eq(2L),anyBoolean(),anyBoolean())).thenReturn(Staff.builder().id(2L).shopId(10L).build());
        when(availability.available()).thenReturn(true);
        var now=OffsetDateTime.now();
        when(settings.status(auth,2L)).thenReturn(new FaceWorkflow.Status(true,true,true,true,true,true,true,true,true,true,1,now,true,now,1,null,"FACE_READY","Ready",null));
        when(images.validate(upload)).thenAnswer(call->new BufferedImage(100,100,BufferedImage.TYPE_INT_RGB));
        when(detection.detectExactlyOne(any())).thenReturn(new FaceDetectionService.Detection(0,0,100,100,List.of(),new FaceDetectionService.Quality(true,List.of())));
        when(embeddings.generate(any(),any())).thenAnswer(call->new FaceEmbeddingService.Embedding(OpenCvFaceModels.VERSION,vector(),128));
        when(cipher.encrypt(anyLong(),anyLong(),anyString(),any())).thenReturn(new FaceTemplateCipher.Sealed(new byte[540],"v1"));
        when(cipher.decrypt(anyLong(),anyLong(),anyString(),anyString(),any())).thenReturn(vector());
        when(store.profile(10,2)).thenReturn(Optional.of(profile(OpenCvFaceModels.VERSION)));
        when(store.consume(actor,2,FaceTokens.hash(token),"ENROLL")).thenReturn(new FaceStore.Ticket(FaceTokens.hash(token),"ENROLL",2,null));
        when(store.consume(actor,2,FaceTokens.hash(token),"VERIFY")).thenReturn(new FaceStore.Ticket(FaceTokens.hash(token),"VERIFY",2,profileId));
    }
    FaceStore.Profile profile(String version){var now=OffsetDateTime.now();return new FaceStore.Profile(profileId,new byte[540],"v1",version,now,now,now);}
    void rejects(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,FaceErrorCode code){assertThatThrownBy(call).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(code));}

    @Test void mockedRegistrationSuccessEncryptsAndPersistsAndReturnsNoEmbedding() {
        var status=workflow.register(auth,2,token,true,upload);
        assertThat(status.registered()).isTrue();
        verify(liveness).requireLivePresentation(any(),argThat(context->context.challenge().equals(token) && context.shopId()==10 && context.staffId()==2),isNull());
        verify(cipher).encrypt(eq(10L),eq(2L),eq(OpenCvFaceModels.VERSION),any());
        verify(store).register(eq(actor),any(),any(),eq(OpenCvFaceModels.VERSION));
        assertThat(status.toString()).doesNotContain("encrypted", "embedding=");
    }
    @Test void missingConsentCannotConsumeChallengeOrPersist() {
        rejects(()->workflow.register(auth,2,token,false,upload),FACE_CONSENT_REQUIRED);
        verifyNoInteractions(store,images,embeddings);
    }

    @Test void firstAuthorizedEnrollmentDoesNotQueryAnExistingProfile() {
        when(store.profile(10,2)).thenReturn(Optional.empty());
        var challenge=workflow.challenge(auth,2,"ENROLL",true);
        assertThat(challenge.purpose()).isEqualTo("ENROLL");
        verify(store,never()).profile(anyLong(),anyLong());
        verify(availability).require(false);
        verify(store).issue(eq(actor),eq(2L),anyString(),eq("ENROLL"),isNull(),eq(60));
    }

    @Test void oversizedPadReceiptCannotReachProviderOrPersistence() {
        rejects(()->workflow.register(auth,2,token,true,upload,"x".repeat(16_385)),FACE_LIVENESS_FAILED);
        verifyNoInteractions(liveness,embeddings,cipher);
        verify(store,never()).register(any(),any(),any(),anyString());
    }
    @ParameterizedTest @EnumSource(value=FaceErrorCode.class,names={"FACE_NOT_DETECTED","FACE_MULTIPLE_DETECTED","FACE_QUALITY_LOW"})
    void badDetectionCannotPersist(FaceErrorCode code) {
        when(detection.detectExactlyOne(any())).thenThrow(new FaceException(code));
        rejects(()->workflow.register(auth,2,token,true,upload),code);
        verify(store,never()).register(any(),any(),any(),anyString());verifyNoInteractions(cipher);
    }
    @Test void failedLivenessCannotRegisterOrVerify() {
        doThrow(new FaceException(FACE_LIVENESS_FAILED)).when(liveness).requireLivePresentation(any(),any(FaceLivenessService.CaptureContext.class),isNull());
        rejects(()->workflow.register(auth,2,token,true,upload),FACE_LIVENESS_FAILED);
        rejects(()->workflow.verify(auth,2,token,upload),FACE_LIVENESS_FAILED);
        verifyNoInteractions(embeddings,cipher);verify(store,never()).grant(any(),any(),any(),anyString());
    }
    @ParameterizedTest @EnumSource(value=FaceErrorCode.class,names={"FACE_AUTH_DISABLED","FACE_MODEL_MISSING","FACE_MODEL_LOAD_FAILED","FACE_LIVENESS_UNAVAILABLE","FACE_THRESHOLD_UNAVAILABLE"})
    void unavailableProviderCannotIssueAnyChallenge(FaceErrorCode code) {
        doThrow(new FaceException(code)).when(availability).require(anyBoolean());
        rejects(()->workflow.challenge(auth,2,"VERIFY",false),code);
        verifyNoInteractions(store,images,embeddings);
    }
    @Test void mockedComparisonSuccessIssuesOnlyServerResult() {
        var result=workflow.verify(auth,2,token,upload);
        assertThat(result.verificationResult()).matches("[A-Za-z0-9_-]{43}");assertThat(result.expiresInSeconds()).isEqualTo(30);
        verify(store).grant(eq(actor),any(),eq(profileId),eq(FaceTokens.hash(result.verificationResult())));
        assertThat(result.toString()).doesNotContain(result.verificationResult());
    }
    @Test void comparisonFailureCannotGrant() {
        float[] other=new float[128];other[1]=1;when(cipher.decrypt(anyLong(),anyLong(),anyString(),anyString(),any())).thenReturn(other);
        rejects(()->workflow.verify(auth,2,token,upload),FACE_VERIFICATION_FAILED);
        verify(store,never()).grant(any(),any(),any(),anyString());
    }
    @Test void incompatibleVersionCannotInferOrGrant() {
        when(store.profile(10,2)).thenReturn(Optional.of(profile("old-model")));
        rejects(()->workflow.verify(auth,2,token,upload),FACE_MODEL_VERSION_MISMATCH);
        verifyNoInteractions(images,embeddings);
    }
    @Test void expiredOrReusedChallengeCannotInfer() {
        when(store.consume(actor,2,FaceTokens.hash(token),"VERIFY")).thenThrow(new FaceException(FACE_CHALLENGE_INVALID));
        rejects(()->workflow.verify(auth,2,token,upload),FACE_CHALLENGE_INVALID);verifyNoInteractions(images,embeddings);
    }
    @Test void rateLimitStopsChallengeBeforeIssuance() {
        when(store.attempt(10,"shop")).thenReturn(121);
        rejects(()->workflow.challenge(auth,2,"VERIFY",false),FACE_RATE_LIMITED);
        verify(store,never()).issue(any(),anyLong(),anyString(),anyString(),any(),anyInt());
    }
    @Test void deletionWorksWhileDisabledAndInvalidatesThroughStore() {
        properties.setAuthEnabled(false);workflow.delete(auth,2);verify(store).delete(10,2);verifyNoInteractions(availability,images);
    }
    @Test void membershipFailureStopsBeforeProviderAccess() {
        when(access.target(eq(actor),eq(2L),anyBoolean(),anyBoolean())).thenThrow(new FaceException(FACE_STAFF_UNAVAILABLE));
        rejects(()->workflow.register(auth,2,token,true,upload),FACE_STAFF_UNAVAILABLE);verifyNoInteractions(availability,store);
    }
    @Test void disabledShopCannotIssueChallengeEvenWhenProvidersAreMockedReady() {
        doThrow(new FaceException(FACE_SHOP_DISABLED)).when(store).requireShopEnabled(10);
        rejects(()->workflow.challenge(auth,2,"VERIFY",false),FACE_SHOP_DISABLED);
        verify(store,never()).issue(any(),anyLong(),anyString(),anyString(),any(),anyInt());
    }
}
