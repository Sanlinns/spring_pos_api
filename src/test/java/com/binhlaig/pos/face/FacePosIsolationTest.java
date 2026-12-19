package com.binhlaig.pos.face;

import com.binhlaig.pos.HomeController;
import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.JwtService;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.face.config.FaceConfiguration;
import com.binhlaig.pos.face.model.FaceModelStatus;
import com.binhlaig.pos.face.service.FaceModelService;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Existing controller and actual security chain, with database collaborators mocked. */
@WebMvcTest(controllers = HomeController.class, properties = {
        "face.auth-enabled=true", "face.detection-model=../invalid.onnx", "spring.config.import="
})
@Import({FaceConfiguration.class, SecurityConfig.class, JwtAuthFilter.class})
class FacePosIsolationTest {
    @Autowired MockMvc mvc;
    @Autowired FaceModelService models;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;

    @Test void moduleConfigurationFailureLeavesExistingApiAndAuthorizationWorking() throws Exception {
        models.initialize();
        assertThat(models.readiness().detectionModel()).isEqualTo(FaceModelStatus.NOT_CONFIGURED);
        assertThat(models.readiness().available()).isFalse();
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.startsWith("POS API is running")));
        mvc.perform(get("/api/staff")).andExpect(status().isUnauthorized());
    }
}
