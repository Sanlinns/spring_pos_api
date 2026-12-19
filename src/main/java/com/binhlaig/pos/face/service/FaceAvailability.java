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
        if(!new OpenCvFaceModels(models).ready()) throw new FaceException(FACE_MODEL_INCOMPATIBLE);
        if(!models.inferenceReady(FACE_DETECTION) || !models.inferenceReady(FACE_EMBEDDING)) throw new FaceException(FACE_MODEL_INVALID);
        if(!liveness.available()) throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        if(!cipher.available()) throw new FaceException(FACE_ENCRYPTION_UNAVAILABLE);
        if(comparison && (properties.getVerificationThreshold()==null || properties.getVerificationThreshold()<=0
                || properties.getVerificationThreshold()>=1 || properties.getCalibrationId()==null || properties.getCalibrationId().isBlank()
                || !OpenCvFaceModels.VERSION.equals(properties.getCalibrationModelVersion()))) throw new FaceException(FACE_THRESHOLD_UNAVAILABLE);
        if(!models.biometricReady(FACE_DETECTION) || !models.biometricReady(FACE_EMBEDDING)) throw new FaceException(FACE_MODEL_NOT_VALIDATED);
    }
    public boolean available(){try{require(true);return true;}catch(FaceException ex){return false;}}

    public record Diagnostics(boolean serverEnabled,boolean detectionReady,boolean embeddingReady,boolean livenessReady,
                              boolean encryptionReady,boolean thresholdReady,boolean enrollmentReady,boolean authenticationReady,
                              com.binhlaig.pos.face.exception.FaceErrorCode code,String message) {}

    /** No inference or model initialization on a status request. All probes use cached loader state. */
    public Diagnostics diagnostics() {
        boolean enrollmentReady=true,authenticationReady=true;
        com.binhlaig.pos.face.exception.FaceErrorCode code=null;String message="Face authentication backend is ready.";
        try{require(false);}catch(FaceException ex){enrollmentReady=false;}
        try{require(true);}catch(FaceException ex){authenticationReady=false;code=ex.getCode();message=ex.getReason();}
        boolean threshold=properties.getVerificationThreshold()!=null && Double.isFinite(properties.getVerificationThreshold())
                && properties.getVerificationThreshold()>0 && properties.getVerificationThreshold()<1
                && properties.getCalibrationId()!=null && !properties.getCalibrationId().isBlank()
                && OpenCvFaceModels.VERSION.equals(properties.getCalibrationModelVersion());
        return new Diagnostics(properties.isAuthEnabled(),models.biometricReady(FACE_DETECTION),models.biometricReady(FACE_EMBEDDING),
                liveness.available(),cipher.available(),threshold,enrollmentReady,authenticationReady,code,message);
    }
}
