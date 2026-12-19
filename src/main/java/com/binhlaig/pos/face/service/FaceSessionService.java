package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.AuthService;
import com.binhlaig.pos.auth.session.ClientMetadata;
import com.binhlaig.pos.auth.session.SessionStore;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FaceSessionService {
    private final FaceAccess access;
    private final FaceAvailability availability;
    private final FaceWorkflow workflow;
    private final FaceStore store;
    private final AuthService auth;
    private final SessionStore sessionStore;
    public FaceSessionService(FaceAccess access,FaceAvailability availability,FaceWorkflow workflow,FaceStore store,AuthService auth,SessionStore sessionStore) {
        this.access=access;this.availability=availability;this.workflow=workflow;this.store=store;this.auth=auth;
        this.sessionStore=sessionStore;
    }
    @Transactional
    public AuthService.LoginResult redeem(Authentication authentication,long staffId,String result,String deviceId,String deviceName,ClientMetadata metadata) {
        var actor=access.actor(authentication,false);access.target(actor,staffId,false,true);
        access.requireDevice(actor,deviceId);
        availability.require(true);workflow.requireShop(actor);workflow.rate(actor,staffId);
        store.redeem(actor,staffId,FaceTokens.hash(result));
        var issuedSession=auth.staffSessionAfterFaceGrant(staffId,actor.shopId(),deviceId,deviceName,metadata);
        // Shared POS handoff must not leave an owner bearer token valid in the cashier's browser.
        sessionStore.revoke(actor.sessionId(),"FACE_POS_SWITCH");
        store.audit(actor.shopId(),staffId,"SESSION","SUCCESS");
        return issuedSession;
    }
}
