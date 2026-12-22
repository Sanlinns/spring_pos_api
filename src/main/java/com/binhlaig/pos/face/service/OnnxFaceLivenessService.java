package com.binhlaig.pos.face.service;

import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import java.awt.image.BufferedImage;
import static com.binhlaig.pos.face.model.FaceModelType.FACE_LIVENESS;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

/** Local PAD plus a separately approved trusted capture/replay verifier. */
public final class OnnxFaceLivenessService implements FaceLivenessService {
    private final FaceProperties properties;
    private final FaceModelService models;
    private final FaceCaptureEvidenceVerifier capture;
    public OnnxFaceLivenessService(FaceProperties properties,FaceModelService models,FaceCaptureEvidenceVerifier capture){
        this.properties=properties;this.models=models;this.capture=capture;
    }
    @Override public boolean available(){
        Double threshold=properties.getLivenessThreshold();
        return properties.isAuthEnabled() && models.biometricReady(FACE_LIVENESS)
                && threshold!=null && Double.isFinite(threshold) && threshold>0 && threshold<1
                && AntiSpoofMn3.VERSION.equals(properties.getLivenessCalibrationModelVersion())
                && properties.getLivenessCalibrationId()!=null && !properties.getLivenessCalibrationId().isBlank()
                && capture!=null && capture.available();
    }
    @Override public void requireLivePresentation(BufferedImage image,String challenge){
        throw new FaceException(properties.isAuthEnabled()?FACE_LIVENESS_UNAVAILABLE:FACE_AUTH_DISABLED);
    }
    @Override public void requireLivePresentation(BufferedImage image,CaptureContext context,String evidence){
        if(!properties.isAuthEnabled())throw new FaceException(FACE_AUTH_DISABLED);
        if(!available())throw new FaceException(FACE_LIVENESS_UNAVAILABLE);
        if(image==null || context==null || context.shopId()<=0 || context.staffId()<=0 || context.sessionId()==null
                || !java.util.Set.of("ENROLL","VERIFY").contains(context.purpose()==null?"":context.purpose())
                || context.challenge()==null || context.challenge().isBlank() || context.challenge().length()>256
                || evidence==null || evidence.isBlank() || evidence.length()>16384)throw new FaceException(FACE_LIVENESS_FAILED);
        try{capture.verifyAndConsume(image,context,evidence);}
        catch(RuntimeException ex){throw new FaceException(FACE_LIVENESS_FAILED);}
        var face=new OpenCvFaceModels(models).detectExactlyOne(image);
        double real=new AntiSpoofMn3(models).evaluate(image,face);
        if(real<properties.getLivenessThreshold())throw new FaceException(FACE_LIVENESS_FAILED);
    }
}
