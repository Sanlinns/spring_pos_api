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
@ActiveProfiles("office-local")
@Import({SheetSecurityConfig.class, OfficeJwtFailClosedTest.Config.class})
class OfficeJwtDiagnosticsTest {
 @Autowired MockMvc mvc;
 @MockitoBean WorkbookService service;
 @Test void reportsSafeFailureCategoryAndCorrelationOnlyInDevelopment() throws Exception {
  String id="12345678-1234-1234-1234-123456789012";
  mvc.perform(get("/api/sheet/workbooks").header("X-Request-ID",id))
   .andExpect(status().isUnauthorized()).andExpect(header().string("X-Request-ID",id))
   .andExpect(header().string("X-Office-Security-Chain","sheet"))
   .andExpect(header().string("X-Office-JWT-Failure","MISSING_BEARER"));
  var key=new SecretKeySpec(new byte[32],"HmacSHA256");
  String wrongIssuer=Jwts.builder().setSubject("account").setIssuer("wrong").setAudience("binhlaig-sheet-api")
   .claim("type","OFFICE").setIssuedAt(new Date()).setExpiration(Date.from(Instant.now().plusSeconds(120)))
   .signWith(key,SignatureAlgorithm.HS256).compact();
  mvc.perform(get("/api/sheet/workbooks").header("Authorization","Bearer "+wrongIssuer))
   .andExpect(status().isUnauthorized()).andExpect(header().string("X-Office-JWT-Failure","INVALID_CLAIM_ISS"));
 }
}
