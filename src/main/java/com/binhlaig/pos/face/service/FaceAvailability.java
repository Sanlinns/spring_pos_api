package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import org.springframework.stereotype.Service;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;
import static com.binhlaig.pos.face.model.FaceModelType.*;

@Service
public class FaceAvailability {
    private final FaceProperties properties;
    private final FaceModelService models;
    private final FaceLivenessService liveness;
    private final FaceTemplateCipher cipher;
    public FaceAvailability(FaceProperties properties,FaceModelService models,FaceLivenessService liveness,FaceTemplateCipher cipher) {
        this.properties=properties;this.models=models;this.liveness=liveness;this.cipher=cipher;
    }
    public void require(boolean comparison) {
        if(!properties.isAuthEnabled()) throw new FaceException(FACE_AUTH_DISABLED);
        if(!properties.validLimits()) throw new FaceException(FACE_SERVICE_UNAVAILABLE);
        models.requireModel(FACE_DETECTION); models.requireModel(FACE_EMBEDDING);
        models.requireModel(FACE_LIVENESS);
        if(!new OpenCvFaceModels(models).ready()) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        if(!models.inferenceReady(FACE_DETECTION) || !models.inferenceReady(FACE_EMBEDDING)) throw new FaceException(FACE_MODEL_INVALID);
        if(!liveness.available()) throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        if(!cipher.available()) throw new FaceException(FACE_ENCRYPTION_UNAVAILABLE);
        if(comparison && !thresholdReady()) throw new FaceException(FACE_THRESHOLD_UNAVAILABLE);
        if(!models.biometricReady(FACE_DETECTION) || !models.biometricReady(FACE_EMBEDDING)) throw new FaceException(FACE_MODEL_NOT_VALIDATED);
    }
    public boolean available(){try{require(true);return true;}catch(FaceException ex){return false;}}

    public record Details(boolean serverEnabled, boolean limitsValid,
                          FaceModelService.ValidationState detection, FaceModelService.ValidationState embedding,
                          FaceModelService.ValidationState liveness, boolean livenessProviderAvailable,
                          boolean encryptionConfigured, boolean activeKeyAvailable, boolean encryptionReady,
                          boolean thresholdReady, boolean enrollmentReady, boolean authenticationReady,
                          java.util.List<String> blockers) {}

    /** Collect every prerequisite independently, without initializing models or exposing secrets. */
    public Details details() {
        var blockers=new java.util.LinkedHashSet<String>();
        if(!properties.isAuthEnabled()) blockers.add(FACE_AUTH_DISABLED.name());
        if(!properties.validLimits()) blockers.add(FACE_SERVICE_UNAVAILABLE.name());
        for(var type:java.util.List.of(FACE_DETECTION,FACE_EMBEDDING,FACE_LIVENESS)) {
            try { models.requireModel(type); } catch(FaceException ex) { blockers.add(ex.getCode().name()); }
        }
        if(!new OpenCvFaceModels(models).ready()) blockers.add(FACE_MODEL_INCOMPATIBLE.name());
        if(!models.inferenceReady(FACE_DETECTION)||!models.inferenceReady(FACE_EMBEDDING)) blockers.add(FACE_MODEL_INVALID.name());
        if(!models.biometricReady(FACE_DETECTION)||!models.biometricReady(FACE_EMBEDDING)) blockers.add(FACE_MODEL_NOT_VALIDATED.name());
        if(!models.biometricReady(FACE_LIVENESS)) blockers.add(FACE_MODEL_NOT_VALIDATED.name());
        if(!liveness.available()) blockers.add(FACE_LIVENESS_UNAVAILABLE.name());
        var encryption=cipher.diagnostics();
        if(!encryption.encryptionReady()) blockers.add(FACE_ENCRYPTION_UNAVAILABLE.name());
        boolean enrollment=blockers.isEmpty();
        boolean threshold=thresholdReady();
        if(!threshold) blockers.add(FACE_THRESHOLD_UNAVAILABLE.name());
        return new Details(properties.isAuthEnabled(),properties.validLimits(),models.validationState(FACE_DETECTION),
                models.validationState(FACE_EMBEDDING),models.validationState(FACE_LIVENESS),liveness.available(),
                encryption.encryptionConfigured(),encryption.activeKeyAvailable(),encryption.encryptionReady(),threshold,
                enrollment,blockers.isEmpty(),java.util.List.copyOf(blockers));
    }

    private boolean thresholdReady() {
        return properties.getVerificationThreshold()!=null && Double.isFinite(properties.getVerificationThreshold())
                && properties.getVerificationThreshold()>0 && properties.getVerificationThreshold()<1
                && properties.getCalibrationId()!=null && !properties.getCalibrationId().isBlank()
                && OpenCvFaceModels.VERSION.equals(properties.getCalibrationModelVersion());
    }

    public record Diagnostics(boolean serverEnabled,boolean detectionReady,boolean embeddingReady,boolean livenessReady,
                              boolean encryptionReady,boolean thresholdReady,boolean enrollmentReady,boolean authenticationReady,
                              com.binhlaig.pos.face.exception.FaceErrorCode code,String message) {}

    /** No inference or model initialization on a status request. All probes use cached loader state. */
    public Diagnostics diagnostics() {
        boolean enrollmentReady=true,authenticationReady=true;
        com.binhlaig.pos.face.exception.FaceErrorCode code=null;String message="Face authentication backend is ready.";
        try{require(false);}catch(FaceException ex){enrollmentReady=false;}
        try{require(true);}catch(FaceException ex){authenticationReady=false;code=ex.getCode();message=ex.getReason();}
        boolean threshold=thresholdReady();
        return new Diagnostics(properties.isAuthEnabled(),models.biometricReady(FACE_DETECTION),models.biometricReady(FACE_EMBEDDING),
                liveness.available(),cipher.available(),threshold,enrollmentReady,authenticationReady,code,message);
    }
}
