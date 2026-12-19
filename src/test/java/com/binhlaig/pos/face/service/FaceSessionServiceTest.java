package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.face.exception.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FaceSessionServiceTest {
    FaceAccess access=mock(FaceAccess.class);
    FaceAvailability availability=mock(FaceAvailability.class);
    FaceWorkflow workflow=mock(FaceWorkflow.class);
    FaceStore store=mock(FaceStore.class);
    AuthService auth=mock(AuthService.class);
    SessionStore sessions=mock(SessionStore.class);
    FaceSessionService service=new FaceSessionService(access,availability,workflow,store,auth,sessions);
    AccountPrincipal actor=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());
    UsernamePasswordAuthenticationToken authentication=new UsernamePasswordAuthenticationToken(actor,null,List.of());
    String token=FaceTokens.create();
    @Test void onlyConsumedServerResultCanIssueStaffSessionAndRevokeSourceOwner() {
        when(access.actor(authentication,false)).thenReturn(actor);
        service.redeem(authentication,2,token,"installation","Till",ClientMetadata.EMPTY);
        var order=inOrder(store,auth,sessions);
        order.verify(store).redeem(actor,2,FaceTokens.hash(token));
        order.verify(auth).staffSessionAfterFaceGrant(2,10,"installation","Till",ClientMetadata.EMPTY);
        order.verify(sessions).revoke(actor.sessionId(),"FACE_POS_SWITCH");
        verify(access).requireDevice(actor,"installation");
    }
    @Test void invalidOrReusedResultCannotIssueSessionOrRevokeSource() {
        when(access.actor(authentication,false)).thenReturn(actor);
        doThrow(new FaceException(FaceErrorCode.FACE_CHALLENGE_INVALID)).when(store).redeem(actor,2,FaceTokens.hash(token));
        assertThatThrownBy(()->service.redeem(authentication,2,token,"installation","Till",ClientMetadata.EMPTY)).isInstanceOf(FaceException.class);
        verifyNoInteractions(auth,sessions);
    }
    @Test void unavailablePadCannotRedeemAnyResult() {
        when(access.actor(authentication,false)).thenReturn(actor);
        doThrow(new FaceException(FaceErrorCode.FACE_LIVENESS_UNAVAILABLE)).when(availability).require(true);
        assertThatThrownBy(()->service.redeem(authentication,2,token,"installation","Till",ClientMetadata.EMPTY)).isInstanceOf(FaceException.class);
        verifyNoInteractions(store,auth,sessions);
    }
    @Test void disabledShopCannotRedeemEvenWithMockedProvidersReady() {
        when(access.actor(authentication,false)).thenReturn(actor);
        doThrow(new FaceException(FaceErrorCode.FACE_SHOP_DISABLED)).when(workflow).requireShop(actor);
        assertThatThrownBy(()->service.redeem(authentication,2,token,"installation","Till",ClientMetadata.EMPTY))
                .isInstanceOfSatisfying(FaceException.class,ex->assertThat(ex.getCode()).isEqualTo(FaceErrorCode.FACE_SHOP_DISABLED));
        verifyNoInteractions(store,auth,sessions);
    }
}
