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
        if(!liveness.available()) throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        if(!cipher.available()) throw new FaceException(FACE_ENCRYPTION_UNAVAILABLE);
        if(comparison && (properties.getVerificationThreshold()==null || properties.getVerificationThreshold()<=0
                || properties.getVerificationThreshold()>=1 || properties.getCalibrationId()==null || properties.getCalibrationId().isBlank()
                || !OpenCvFaceModels.VERSION.equals(properties.getCalibrationModelVersion()))) throw new FaceException(FACE_THRESHOLD_UNAVAILABLE);
    }
    public boolean available(){try{require(true);return true;}catch(FaceException ex){return false;}}
}
