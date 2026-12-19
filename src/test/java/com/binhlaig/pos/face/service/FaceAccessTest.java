package com.binhlaig.pos.face.service;

import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.session.SessionStore;
import com.binhlaig.pos.face.exception.FaceException;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FaceAccessTest {
    StaffRepository staff=mock(StaffRepository.class);
    FaceAccess access=new FaceAccess(mock(AccountContextService.class),staff,mock(SessionStore.class));
    @Test void wrongShopOrInactiveStaffAreRejected() {
        var owner=new AccountPrincipal(AccountPrincipal.AccountType.USER,1L,10L,UUID.randomUUID());
        when(staff.findByIdAndShopId(2L,10L)).thenReturn(Optional.empty());
        assertThatThrownBy(()->access.target(owner,2,true,true)).isInstanceOf(FaceException.class);
        when(staff.findByIdAndShopId(2L,10L)).thenReturn(Optional.of(Staff.builder().id(2L).shopId(10L).status("inactive").build()));
        assertThatThrownBy(()->access.target(owner,2,true,true)).isInstanceOf(FaceException.class);
        assertThat(access.target(owner,2,true,false)).isNotNull();
    }
    @Test void staffMayOnlyClaimTheirOwnPrimaryKey() {
        var actor=new AccountPrincipal(AccountPrincipal.AccountType.STAFF,2L,10L,UUID.randomUUID());
        assertThatThrownBy(()->access.target(actor,3,false,true)).isInstanceOf(FaceException.class);verifyNoInteractions(staff);
    }
}
