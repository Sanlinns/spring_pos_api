package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.session.SessionStore;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.face.exception.FaceException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import static com.binhlaig.pos.face.exception.FaceErrorCode.*;

@Service
public class FaceAccess {
    private final AccountContextService contexts;
    private final StaffRepository staff;
    private final SessionStore sessions;
    public FaceAccess(AccountContextService contexts,StaffRepository staff,SessionStore sessions) {
        this.contexts=contexts;this.staff=staff;this.sessions=sessions;
    }
    public AccountPrincipal actor(Authentication authentication,boolean owner) {
        var context=owner?contexts.requireOwner(authentication):contexts.resolve(authentication);
        var actor=context.principal();
        if(!owner && actor.accountType()==AccountPrincipal.AccountType.USER && !"ADMIN".equals(context.role()))
            throw new FaceException(FACE_FORBIDDEN);
        if(sessions.find(actor.sessionId()).filter(session->session.active() && session.shopId().equals(actor.shopId())
                && session.accountId().equals(actor.accountId()) && session.accountType().equals(actor.accountType().name())).isEmpty())
            throw new FaceException(FACE_FORBIDDEN);
        return actor;
    }
    public Staff target(AccountPrincipal actor,long staffId,boolean owner,boolean active) {
        if(!owner && actor.accountType()==AccountPrincipal.AccountType.STAFF && actor.accountId()!=staffId)
            throw new FaceException(FACE_FORBIDDEN);
        var member=staff.findByIdAndShopId(staffId,actor.shopId()).orElseThrow(()->new FaceException(FACE_STAFF_UNAVAILABLE));
        if(active && member.getStatus()!=null && "inactive".equalsIgnoreCase(member.getStatus().trim()))
            throw new FaceException(FACE_STAFF_UNAVAILABLE);
        return member;
    }

    public void requireDevice(AccountPrincipal actor,String deviceId) {
        if(sessions.find(actor.sessionId()).filter(session->session.active() && session.deviceId().equals(deviceId)).isEmpty())
            throw new FaceException(FACE_FORBIDDEN);
    }
}
