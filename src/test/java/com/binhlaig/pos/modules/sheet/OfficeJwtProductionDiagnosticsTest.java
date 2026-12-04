package com.binhlaig.pos.modules.sheet;

import com.binhlaig.pos.modules.sheet.controller.WorkbookController;
import com.binhlaig.pos.modules.sheet.security.SheetSecurityConfig;
import com.binhlaig.pos.modules.sheet.service.WorkbookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Date;
import java.time.Instant;
import io.jsonwebtoken.*;
import javax.crypto.spec.SecretKeySpec;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(value=WorkbookController.class, properties={
 "office.jwt.diagnostics-enabled=true", "office.jwt.secret-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="},
 excludeFilters=@org.springframework.context.annotation.ComponentScan.Filter(
 type=org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE, classes=com.binhlaig.pos.auth.jwt.JwtAuthFilter.class))
@ActiveProfiles("production")
@Import({SheetSecurityConfig.class, OfficeJwtFailClosedTest.Config.class})
class OfficeJwtProductionDiagnosticsTest {
 @Autowired MockMvc mvc;
 @MockitoBean WorkbookService service;
 @Test void productionNeverExposesDevelopmentDiagnostics() throws Exception {
  mvc.perform(get("/api/sheet/workbooks"))
   .andExpect(status().isUnauthorized()).andExpect(header().exists("X-Request-ID"))
   .andExpect(header().doesNotExist("X-Office-JWT-Failure"))
   .andExpect(header().doesNotExist("X-Office-Security-Chain"));
 }
}
