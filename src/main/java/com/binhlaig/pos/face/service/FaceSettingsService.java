package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.face.exception.FaceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.OffsetDateTime;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

@Service
public class FaceSettingsService {
    private static final Logger LOG=LoggerFactory.getLogger(FaceSettingsService.class);
    private final FaceAccess access;
    private final FaceStore store;
    private final FaceAvailability availability;
    private final FaceModelService models;

    public FaceSettingsService(FaceAccess access,FaceStore store,FaceAvailability availability,FaceModelService models) {
        this.access=access;this.store=store;this.availability=availability;this.models=models;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public FaceWorkflow.Status status(Authentication authentication,Long staffId) {
        var actor=access.actor(authentication,true);
        if(staffId!=null)access.target(actor,staffId,true,false);
        try{return response(actor,staffId,store.settings(actor.shopId()),false);}
        catch(DataAccessException ex){throw unavailable();}
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public FaceWorkflow.Status settings(Authentication authentication) {
        var actor=access.actor(authentication,true);
        try{return response(actor,null,store.settings(actor.shopId()),true);}
        catch(DataAccessException ex){throw unavailable();}
    }

    @Transactional
    public FaceWorkflow.Status update(Authentication authentication,boolean enabled,Long expectedVersion) {
        var actor=access.actor(authentication,true);
        // Disabling never requires files, native code, keys, calibration or PAD.
        if(enabled)availability.require(false);
        try{return response(actor,null,store.updateSettings(actor,enabled,expectedVersion),true);}
        catch(DataAccessException ex){throw unavailable();}
    }

    private FaceWorkflow.Status response(AccountPrincipal actor,Long staffId,FaceStore.ShopSettings settings,boolean settingsView) {
        var stats=store.registrationStats(actor.shopId());
        var profile=staffId==null?new FaceStore.ProfileStatus(false,null):store.profileStatus(actor.shopId(),staffId);
        var diagnostic=availability.diagnostics();
        boolean ready=diagnostic.authenticationReady() && settings.enabled();
        String code=diagnostic.code()==null?(settings.enabled()?"FACE_READY":FACE_SHOP_DISABLED.name()):diagnostic.code().name();
        String message=diagnostic.code()==null?(settings.enabled()?diagnostic.message():new FaceException(FACE_SHOP_DISABLED).getReason()):diagnostic.message();
        LOG.info("face_status serverEnabled={} shopEnabled={} detectionReady={} embeddingReady={} livenessReady={} encryptionReady={} authenticationReady={} code={}",
                diagnostic.serverEnabled(),settings.enabled(),diagnostic.detectionReady(),diagnostic.embeddingReady(),diagnostic.livenessReady(),diagnostic.encryptionReady(),ready,code);
        return new FaceWorkflow.Status(true,settingsView?settings.enabled():diagnostic.serverEnabled(),diagnostic.serverEnabled(),ready,
                diagnostic.authenticationReady(),ready,diagnostic.enrollmentReady() && settings.enabled(),ready,true,settings.enabled(),
                stats.registeredCount(),latest(stats.updatedAt(),settings.updatedAt()),profile.registered(),profile.registeredAt(),settings.version(),
                models.readiness(),code,message,details(settings.enabled()));
    }

    private FaceWorkflow.DiagnosticStatus details(boolean enabled) {
        var backend=availability.details();
        var blockers=new java.util.ArrayList<>(backend.blockers());
        if(!enabled) blockers.add(FACE_SHOP_DISABLED.name());
        return new FaceWorkflow.DiagnosticStatus(enabled,enabled && backend.enrollmentReady(),
                enabled && backend.authenticationReady(),backend,java.util.List.copyOf(blockers));
    }

    private OffsetDateTime latest(OffsetDateTime a,OffsetDateTime b){return a==null?b:b==null?a:a.isAfter(b)?a:b;}
    private FaceException unavailable(){
        LOG.warn("face_status code={} storageAvailable=false",FACE_SETTINGS_UNAVAILABLE);
        return new FaceException(FACE_SETTINGS_UNAVAILABLE);
    }
}
