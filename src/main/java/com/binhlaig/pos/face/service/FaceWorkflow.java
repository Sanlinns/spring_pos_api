package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.face.config.FaceProperties;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.face.validation.FaceImageValidator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.time.OffsetDateTime;
import java.util.*;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

@Service
public class FaceWorkflow {
    private final FaceProperties properties;
    private final FaceModelService models;
    private final FaceAvailability availability;
    private final FaceAccess access;
    private final FaceStore store;
    private final FaceTemplateCipher cipher;
    private final FaceImageValidator images;
    private final FaceDetectionService detection;
    private final FaceEmbeddingService embeddings;
    private final FaceLivenessService liveness;
    private final java.util.concurrent.Semaphore captureSlots;
    private final FaceSettingsService settings;

    public FaceWorkflow(FaceProperties properties,FaceModelService models,FaceAvailability availability,FaceAccess access,
                        FaceStore store,FaceTemplateCipher cipher,FaceImageValidator images,FaceDetectionService detection,
                        FaceEmbeddingService embeddings,FaceLivenessService liveness,FaceSettingsService settings) {
        this.properties=properties;this.models=models;this.availability=availability;this.access=access;this.store=store;
        this.cipher=cipher;this.images=images;this.detection=detection;this.embeddings=embeddings;this.liveness=liveness;
        captureSlots=new java.util.concurrent.Semaphore(properties.validLimits()?properties.getMaxConcurrentRequests():1);
        this.settings=settings;
    }

    public record Status(boolean ok,boolean enabled,boolean serverEnabled,boolean available,boolean backendReady,
                         boolean authenticationReady,boolean enrollmentSupported,boolean verificationSupported,
                         boolean settingsSupported,boolean shopEnabled,long registeredCount,OffsetDateTime updatedAt,
                         boolean registered,OffsetDateTime registeredAt,long version,FaceModelService.Readiness modelReadiness,
                         String code,String message, DiagnosticStatus diagnostics) {}
    public record Challenge(String challenge,String purpose,long staffId,int expiresInSeconds) {
        @Override public String toString(){return "FaceChallenge[redacted]";}
    }
    public record Result(String verificationResult,long staffId,int expiresInSeconds) {
        @Override public String toString(){return "FaceResult[redacted]";}
    }

    public Status status(Authentication authentication,Long staffId) {
        return settings.status(authentication,staffId);
    }

    public record DiagnosticStatus(boolean shopEnabled, boolean enrollmentReady, boolean authenticationReady,
                                   FaceAvailability.Details backend, java.util.List<String> blockers) {}

    public DiagnosticStatus diagnostics(Authentication authentication) {
        var actor=access.actor(authentication,true);
        var backend=availability.details();
        boolean enabled=store.settings(actor.shopId()).enabled();
        var blockers=new ArrayList<>(backend.blockers());
        if(!enabled) blockers.add(FACE_SHOP_DISABLED.name());
        return new DiagnosticStatus(enabled,enabled && backend.enrollmentReady(),enabled && backend.authenticationReady(),backend,List.copyOf(blockers));
    }

    public Status settings(Authentication authentication){return settings.settings(authentication);}
    public Status updateSettings(Authentication authentication,boolean enabled,Long version){return settings.update(authentication,enabled,version);}
    void requireShop(com.binhlaig.pos.auth.AccountPrincipal actor){store.requireShopEnabled(actor.shopId());}

    public Challenge challenge(Authentication authentication,long staffId,String purpose,boolean consent) {
        if(!Set.of("ENROLL","VERIFY").contains(purpose)) throw new FaceException(FACE_CHALLENGE_INVALID);
        boolean enroll="ENROLL".equals(purpose);
        var actor=access.actor(authentication,enroll);access.target(actor,staffId,enroll,true);
        if(enroll && !consent) throw new FaceException(FACE_CONSENT_REQUIRED);
        availability.require(!enroll); requireShop(actor); rate(actor,staffId);
        UUID profileId=enroll?null:store.profile(actor.shopId(),staffId).orElseThrow(()->new FaceException(FACE_NOT_REGISTERED)).id();
        String token=FaceTokens.create();store.issue(actor,staffId,FaceTokens.hash(token),purpose,profileId,60);
        return new Challenge(token,purpose,staffId,60);
    }

    public Status register(Authentication authentication,long staffId,String challenge,boolean consent,MultipartFile upload) {
        return register(authentication,staffId,challenge,consent,upload,null);
    }

    public Status register(Authentication authentication,long staffId,String challenge,boolean consent,MultipartFile upload,String padEvidence) {
        var actor=access.actor(authentication,true);access.target(actor,staffId,true,true);
        if(!consent) throw new FaceException(FACE_CONSENT_REQUIRED);
        availability.require(false);requireShop(actor);rate(actor,staffId);
        var ticket=store.consume(actor,staffId,FaceTokens.hash(challenge),"ENROLL");
        if(!captureSlots.tryAcquire()) throw new FaceException(FACE_SERVICE_BUSY);
        try {
            var image=images.validate(upload);
            try {
                var face=detection.detectExactlyOne(image);
                if(padEvidence!=null && padEvidence.length()>16_384) throw new FaceException(FACE_LIVENESS_FAILED);
                liveness.requireLivePresentation(image,new FaceLivenessService.CaptureContext(actor.shopId(),staffId,actor.sessionId(),"ENROLL",challenge),padEvidence);
                try(var embedding=embeddings.generate(image,face)) {
                    float[] values=embedding.values();
                    try {store.register(actor,ticket,cipher.encrypt(actor.shopId(),staffId,embedding.modelVersion(),values),embedding.modelVersion());}
                    finally {Arrays.fill(values,0);}
                }
            } finally {image.flush();}
            return status(authentication,staffId);
        } catch(FaceException ex) {store.audit(actor.shopId(),staffId,"ENROLL",ex.getCode().name());throw ex;}
        finally {captureSlots.release();}
    }

    public Result verify(Authentication authentication,long staffId,String challenge,MultipartFile upload) {
        return verify(authentication,staffId,challenge,upload,null);
    }

    public Result verify(Authentication authentication,long staffId,String challenge,MultipartFile upload,String padEvidence) {
        var actor=access.actor(authentication,false);access.target(actor,staffId,false,true);
        availability.require(true);requireShop(actor);rate(actor,staffId);
        var ticket=store.consume(actor,staffId,FaceTokens.hash(challenge),"VERIFY");
        if(!captureSlots.tryAcquire()) throw new FaceException(FACE_SERVICE_BUSY);
        try {
            var profile=store.profile(actor.shopId(),staffId).orElseThrow(()->new FaceException(FACE_NOT_REGISTERED));
            if(!profile.id().equals(ticket.profileId())) throw new FaceException(FACE_CHALLENGE_INVALID);
            if(!OpenCvFaceModels.VERSION.equals(profile.modelVersion())) throw new FaceException(FACE_MODEL_VERSION_MISMATCH);
            var image=images.validate(upload);
            try {
                var face=detection.detectExactlyOne(image);
                if(padEvidence!=null && padEvidence.length()>16_384) throw new FaceException(FACE_LIVENESS_FAILED);
                liveness.requireLivePresentation(image,new FaceLivenessService.CaptureContext(actor.shopId(),staffId,actor.sessionId(),"VERIFY",challenge),padEvidence);
                try(var embedding=embeddings.generate(image,face)) {
                    if(!profile.modelVersion().equals(embedding.modelVersion())) throw new FaceException(FACE_MODEL_VERSION_MISMATCH);
                    float[] presented=embedding.values();
                    float[] enrolled=null;
                    try {
                        enrolled=cipher.decrypt(actor.shopId(),staffId,profile.modelVersion(),profile.keyVersion(),profile.encrypted());
                        double similarity=cosine(presented,enrolled);
                        if(similarity<properties.getVerificationThreshold()) throw new FaceException(FACE_VERIFICATION_FAILED);
                    } finally {Arrays.fill(presented,0);if(enrolled!=null)Arrays.fill(enrolled,0);}
                }
            } finally {image.flush();}
            String result=FaceTokens.create();store.grant(actor,ticket,profile.id(),FaceTokens.hash(result));
            return new Result(result,staffId,30);
        } catch(FaceException ex) {store.audit(actor.shopId(),staffId,"VERIFY",ex.getCode().name());throw ex;}
        finally {captureSlots.release();}
    }

    static double cosine(float[] a,float[] b) {
        if(a.length!=128 || b.length!=128) throw new FaceException(FACE_MODEL_VERSION_MISMATCH);
        double dot=0,aa=0,bb=0;
        for(int i=0;i<a.length;i++) {
            if(!Float.isFinite(a[i]) || !Float.isFinite(b[i])) throw new FaceException(FACE_TEMPLATE_INVALID);
            dot+=(double)a[i]*b[i];aa+=(double)a[i]*a[i];bb+=(double)b[i]*b[i];
        }
        if(aa<1e-12 || bb<1e-12) throw new FaceException(FACE_TEMPLATE_INVALID);
        return Math.clamp(dot/Math.sqrt(aa*bb),-1,1);
    }

    public void delete(Authentication authentication,long staffId) {
        var actor=access.actor(authentication,true);access.target(actor,staffId,true,false);store.delete(actor.shopId(),staffId);
    }

    public void rotate(Authentication authentication,long staffId) {
        var actor=access.actor(authentication,true);access.target(actor,staffId,true,false);store.rotate(actor.shopId(),staffId,cipher);
    }

    void rate(AccountPrincipal actor,long staffId) {
        if(store.attempt(actor.shopId(),"shop")>120 || store.attempt(actor.shopId(),"staff:"+staffId)>12
                || store.attempt(actor.shopId(),"session:"+actor.sessionId())>30) throw new FaceException(FACE_RATE_LIMITED);
    }
}
