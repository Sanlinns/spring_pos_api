package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

class FaceAvailabilityTest {
    FaceProperties properties=new FaceProperties();
    FaceModelService models=mock(FaceModelService.class);
    FaceLivenessService liveness=mock(FaceLivenessService.class);
    FaceTemplateCipher cipher=mock(FaceTemplateCipher.class);
    FaceAvailability availability=new FaceAvailability(properties,models,liveness,cipher);
    void technicallyReady() {
        properties.setAuthEnabled(true);
        Map<String,List<Long>> outputs=new HashMap<>();
        for(int stride:new int[]{8,16,32})for(var head:Map.of("cls",1L,"obj",1L,"bbox",4L,"kps",10L).entrySet())
            outputs.put(head.getKey()+"_"+stride,List.of(1L,(long)(640/stride)*(640/stride),head.getValue()));
        when(models.metadata(FACE_DETECTION)).thenReturn(Optional.of(new FaceModelMetadata(OpenCvFaceModels.YUNET_SHA,Map.of("input",List.of(1L,3L,640L,640L)),outputs,false)));
        when(models.metadata(FACE_EMBEDDING)).thenReturn(Optional.of(new FaceModelMetadata(OpenCvFaceModels.SFACE_SHA,Map.of("input",List.of(1L,3L,112L,112L)),Map.of("output",List.of(1L,128L)),false)));
        when(models.inferenceReady(any())).thenReturn(true);
    }
    @Test void missingPadCannotBeOverriddenByLoadedModels() {
        technicallyReady();
        assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(FACE_LIVENESS_UNAVAILABLE));
        assertThat(availability.diagnostics().authenticationReady()).isFalse();
    }
    @Test void invalidKeysRemainUnavailableEvenWithMockedPad() {
        technicallyReady();when(liveness.available()).thenReturn(true);
        assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(FACE_ENCRYPTION_UNAVAILABLE));
    }
    @Test void calibrationAndBiometricApprovalAreSeparateFromInference() {
        technicallyReady();when(liveness.available()).thenReturn(true);when(cipher.available()).thenReturn(true);
        assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(FACE_THRESHOLD_UNAVAILABLE));
        properties.setVerificationThreshold(.8);properties.setCalibrationId("synthetic-test-policy");properties.setCalibrationModelVersion(OpenCvFaceModels.VERSION);
        assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(FACE_MODEL_NOT_VALIDATED));
    }

    @Test void diagnosticsCollectAllIndependentBlockersWithoutLoadingOrInference() {
        properties.setAuthEnabled(true);
        when(cipher.diagnostics()).thenReturn(new FaceTemplateCipher.Diagnostics(false,false,false));
        doThrow(new FaceException(FACE_MODEL_MISSING)).when(models).requireModel(any());
        var diagnostic=availability.details();
        assertThat(diagnostic.blockers()).contains(FACE_MODEL_MISSING.name(),FACE_MODEL_NOT_VALIDATED.name(),
                FACE_LIVENESS_UNAVAILABLE.name(),FACE_ENCRYPTION_UNAVAILABLE.name(),FACE_THRESHOLD_UNAVAILABLE.name());
        assertThat(diagnostic.enrollmentReady()).isFalse();assertThat(diagnostic.authenticationReady()).isFalse();
        verify(models,never()).initialize();
    }

    @Test void approvedEnrollmentDoesNotNeedComparisonCalibration() {
        technicallyReady();when(liveness.available()).thenReturn(true);when(cipher.available()).thenReturn(true);
        when(models.biometricReady(any())).thenReturn(true);
        assertThatCode(()->availability.require(false)).doesNotThrowAnyException();
        assertThatThrownBy(()->availability.require(true)).isInstanceOfSatisfying(FaceException.class,
                ex->assertThat(ex.getCode()).isEqualTo(FACE_THRESHOLD_UNAVAILABLE));
    }
}
