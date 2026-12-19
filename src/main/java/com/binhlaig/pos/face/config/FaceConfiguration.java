package com.binhlaig.pos.face.config;

import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.service.*;
import com.binhlaig.pos.face.validation.FaceImageValidator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.binhlaig.pos.face.exception.FaceErrorCode.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FaceProperties.class)
public class FaceConfiguration {
    @Bean(destroyMethod = "")
    public FaceModelService faceModelService(FaceProperties properties) { return new FaceModelService(properties); }

    @Bean
    public FaceImageValidator faceImageValidator(FaceProperties properties) { return new FaceImageValidator(properties); }

    @Bean
    public FaceDetectionService faceDetectionService(FaceModelService models) { return new OpenCvFaceModels(models)::detectExactlyOne; }

    @Bean
    public FaceEmbeddingService faceEmbeddingService(FaceModelService models) {
        return new OpenCvFaceModels(models)::generate;
    }

    @Bean
    public FaceLivenessService faceLivenessService(FaceProperties properties) {
        return (image, challenge) -> {
            if (!properties.isAuthEnabled()) throw new FaceException(FACE_AUTH_DISABLED);
            throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        };
    }

    @Bean
    public FaceVerificationService faceVerificationService(FaceProperties properties, FaceLivenessService liveness) {
        return (authentication, staffId, image, challenge) -> {
            if (!properties.isAuthEnabled()) throw new FaceException(FACE_AUTH_DISABLED);
            liveness.requireLivePresentation(image, challenge);
            // Even replacing PAD alone cannot enable an unvalidated verification provider.
            throw new FaceException(FACE_SERVICE_UNAVAILABLE);
        };
    }

    @Bean
    public HealthIndicator faceHealthIndicator(FaceModelService models) {
        // Optional module must never mark the POS DOWN. Default Actuator policy hides details.
        return () -> Health.up().withDetail("face", models.readiness()).build();
    }
}
