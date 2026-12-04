package com.binhlaig.pos.modules.sheet;

import com.binhlaig.pos.modules.sheet.controller.WorkbookController;
import com.binhlaig.pos.modules.sheet.security.SheetSecurityConfig;
import com.binhlaig.pos.modules.sheet.service.WorkbookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.cors.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value=WorkbookController.class, properties={"office.jwt.secret-base64=invalid!"},
 excludeFilters=@org.springframework.context.annotation.ComponentScan.Filter(
  type=org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE,
  classes=com.binhlaig.pos.auth.jwt.JwtAuthFilter.class))
@Import({SheetSecurityConfig.class, OfficeJwtFailClosedTest.Config.class})
class OfficeJwtFailClosedTest {
 @TestConfiguration static class Config {
  @Bean CorsConfigurationSource corsConfigurationSource() {
   var source=new UrlBasedCorsConfigurationSource();
   source.registerCorsConfiguration("/**", new CorsConfiguration());
   return source;
  }
 }
 @Autowired MockMvc mvc;
 @MockitoBean WorkbookService service;
 @Test void invalidKeyDoesNotPreventStartupAndRejectsAllSheetAccess() throws Exception {
  mvc.perform(get("/api/sheet/workbooks")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/sheet/workbooks").header("Authorization","Bearer invalid"))
   .andExpect(status().isUnauthorized());
  verifyNoInteractions(service);
 }
}
