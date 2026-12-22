package com.binhlaig.pos.face;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.face.exception.*;
import com.binhlaig.pos.face.service.*;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FaceController.class)
@Import({SecurityConfig.class,JwtAuthFilter.class})
class FaceControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean FaceWorkflow workflow;
    @MockitoBean FaceSessionService faceSessions;
    @MockitoBean SessionCookies cookies;
    @MockitoBean ClientMetadataResolver metadata;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;
    static UsernamePasswordAuthenticationToken account(String role) {
        boolean owner=role.equals("ADMIN");return new UsernamePasswordAuthenticationToken(new AccountPrincipal(
                owner?AccountPrincipal.AccountType.USER:AccountPrincipal.AccountType.STAFF,owner?1L:2L,10L,UUID.randomUUID()),null,
                List.of(new SimpleGrantedAuthority("ROLE_"+role)));
    }
    @Test void anonymousCannotAccessFaceApis() throws Exception {
        mvc.perform(get("/api/staff/face/status")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/staff/face/diagnostics")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/staff/face/challenge").contentType("application/json").content("{\"staffId\":2,\"purpose\":\"VERIFY\"}"))
                .andExpect(status().isUnauthorized());verifyNoInteractions(workflow);
    }
    @Test void staffCannotRegisterReadOwnerStatusDeleteOrRotate() throws Exception {
        var staff=account("STAFF");
        mvc.perform(multipart("/api/staff/face/register").file(new MockMultipartFile("image",new byte[]{1})).param("staffId","2").param("challenge","token").param("consent","true").with(authentication(staff)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FACE_FORBIDDEN"));
        mvc.perform(get("/api/staff/face/2").with(authentication(staff))).andExpect(status().isForbidden());
        mvc.perform(get("/api/staff/face/diagnostics").with(authentication(staff))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/staff/face/2").with(authentication(staff))).andExpect(status().isForbidden());
        mvc.perform(post("/api/staff/face/2/rotate-key").with(authentication(staff))).andExpect(status().isForbidden());verifyNoInteractions(workflow);
    }
    @Test void missingModelsUseSafeUnavailableEnvelopeAndNoCaching() throws Exception {
        when(workflow.challenge(any(),eq(2L),eq("VERIFY"),eq(false))).thenThrow(new FaceException(FaceErrorCode.FACE_MODEL_MISSING));
        mvc.perform(post("/api/staff/face/challenge").with(authentication(account("ADMIN"))).contentType("application/json").content("{\"staffId\":2,\"purpose\":\"VERIFY\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FACE_MODEL_MISSING"))
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store"))).andExpect(jsonPath("$.stackTrace").doesNotExist());
    }
    @Test void ownerDeletionCallsWorkflow() throws Exception {
        mvc.perform(delete("/api/staff/face/2").with(authentication(account("ADMIN")))).andExpect(status().isNoContent());
        verify(workflow).delete(any(),eq(2L));
    }

    static FaceWorkflow.Status disabledStatus(){return new FaceWorkflow.Status(true,false,false,false,false,false,false,false,true,false,0,null,false,null,0,
            new FaceModelService.Readiness(false,false,com.binhlaig.pos.face.model.FaceModelStatus.DISABLED,com.binhlaig.pos.face.model.FaceModelStatus.DISABLED,com.binhlaig.pos.face.model.FaceModelStatus.DISABLED),"FACE_AUTH_DISABLED","Face authentication is disabled.",null);}

    @Test void disabledStatusAndLiteralSettingsGetReturnCompleteContractInsteadOf404() throws Exception {
        when(workflow.status(any(),isNull())).thenReturn(disabledStatus());when(workflow.settings(any())).thenReturn(disabledStatus());
        for(String path:List.of("/api/staff/face/status","/api/staff/face/settings"))
            mvc.perform(get(path).with(authentication(account("ADMIN")))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true)).andExpect(jsonPath("$.enabled").value(false))
                    .andExpect(jsonPath("$.backendReady").value(false)).andExpect(jsonPath("$.authenticationReady").value(false))
                    .andExpect(jsonPath("$.enrollmentSupported").value(false)).andExpect(jsonPath("$.verificationSupported").value(false))
                    .andExpect(jsonPath("$.settingsSupported").value(true)).andExpect(jsonPath("$.registeredCount").value(0))
                    .andExpect(jsonPath("$.code").value("FACE_AUTH_DISABLED"))
                    .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("private"),org.hamcrest.Matchers.containsString("no-store"))));
        verify(workflow,never()).status(any(),anyLong());
    }
    @Test void settingsPutExistsAndDisablingIsNotConfusedWithStaffPath() throws Exception {
        when(workflow.updateSettings(any(),eq(false),isNull())).thenReturn(disabledStatus());
        mvc.perform(put("/api/staff/face/settings").with(authentication(account("ADMIN"))).contentType("application/json").content("{\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.shopEnabled").value(false));
        mvc.perform(put("/api/staff/face/settings").with(authentication(account("ADMIN"))).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("FACE_SETTINGS_INVALID"));
    }
    @Test void cashierCannotModifyOrReadSettingsAndAnonymousCannotReadStatus() throws Exception {
        mvc.perform(get("/api/staff/face/settings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/staff/face/settings").with(authentication(account("STAFF")))).andExpect(status().isForbidden());
        mvc.perform(put("/api/staff/face/settings").with(authentication(account("STAFF"))).contentType("application/json").content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());verifyNoInteractions(workflow);
    }
    @Test void blockedEnableReturnsMeaningful503InsteadOfNotFound() throws Exception {
        when(workflow.updateSettings(any(),eq(true),isNull())).thenThrow(new FaceException(FaceErrorCode.FACE_LIVENESS_UNAVAILABLE));
        mvc.perform(put("/api/staff/face/settings").with(authentication(account("ADMIN"))).contentType("application/json").content("{\"enabled\":true}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FACE_LIVENESS_UNAVAILABLE"));
    }
}
