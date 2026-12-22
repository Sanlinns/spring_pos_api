package com.binhlaig.pos.face;

import com.binhlaig.pos.face.config.*;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.model.FaceModelStatus;
import com.binhlaig.pos.face.service.*;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** Isolated Spring contexts do not connect to the POS database or read local credentials. */
class FaceConfigurationTest {
    final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(FaceConfiguration.class);

    @Test void defaultContextStartsAndEveryContractRejects() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FaceModelService.class).readiness().enabled()).isFalse();
            rejects(() -> context.getBean(FaceDetectionService.class).detectExactlyOne(null), FACE_AUTH_DISABLED);
            rejects(() -> context.getBean(FaceEmbeddingService.class).generate(null, null), FACE_AUTH_DISABLED);
            rejects(() -> context.getBean(FaceLivenessService.class).requireLivePresentation(null, null), FACE_AUTH_DISABLED);
            rejects(() -> context.getBean(FaceVerificationService.class).verifyClaimedStaff(null, 1, null, null), FACE_AUTH_DISABLED);
        });
    }

    @Test void enabledMissingModelsContextStartsAndHealthStaysUp() {
        runner.withPropertyValues("face.auth-enabled=true", "face.model-directory=target/nonexistent-face-models")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var models = context.getBean(FaceModelService.class);
                    models.initialize();
                    assertThat(models.readiness().detectionModel()).isEqualTo(FaceModelStatus.MODEL_MISSING);
                    assertThat(context.getBean("faceHealthIndicator", HealthIndicator.class).health().getStatus()).isEqualTo(Status.UP);
                    rejects(() -> context.getBean(FaceDetectionService.class).detectExactlyOne(null), FACE_MODEL_MISSING);
                    rejects(() -> context.getBean(FaceVerificationService.class).verifyClaimedStaff(null, 1, null, "challenge"), FACE_LIVENESS_UNAVAILABLE);
                });
    }

    @Test void malformedOptionalBindingDoesNotBreakContext() {
        runner.withPropertyValues("face.auth-enabled=invalid", "face.inference-threads=invalid",
                "face.verification-threshold=invalid").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(FaceProperties.class).isAuthEnabled()).isFalse();
        });
    }

    @Test void legacySingleImagePadCannotSilentlySatisfyProtectedEvidenceProtocol() {
        FaceLivenessService legacy=(image,challenge)->{};
        rejects(()->legacy.requireLivePresentation(null,new FaceLivenessService.CaptureContext(1,2,
                java.util.UUID.randomUUID(),"ENROLL","challenge"),"client-says-live"),FACE_LIVENESS_UNAVAILABLE);
    }

    @Test void errorsUseExistingEnvelopeWithoutNativeDetails() {
        var response = new GlobalExceptionHandler().handleFace(new FaceException(FACE_MODEL_LOAD_FAILED),
                new MockHttpServletRequest("POST", "/internal-test"));
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(((java.util.Map<?, ?>) response.getBody()).keySet().stream().map(Object::toString).toList())
                .contains("timestamp", "status", "code", "error", "message", "path");
        assertThat(response.getBody().toString()).doesNotContain("stackTrace", "C:\\", "onnx");
    }

    static void rejects(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, FaceErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(FaceException.class, ex -> assertThat(ex.getCode()).isEqualTo(code));
    }
}
