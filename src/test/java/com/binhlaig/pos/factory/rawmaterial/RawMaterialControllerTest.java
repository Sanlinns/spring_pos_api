package com.binhlaig.pos.factory.rawmaterial;

import com.binhlaig.pos.common.GlobalExceptionHandler;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RawMaterialControllerTest {
 RawMaterialService service=mock(RawMaterialService.class);
 MockMvc mvc=MockMvcBuilders.standaloneSetup(new RawMaterialController(service))
   .setControllerAdvice(new RawMaterialExceptionHandler(),new GlobalExceptionHandler()).build();
 @Test void stockAndMovementAndReceivingRoutesSelectCorrectHistory() throws Exception {
  when(service.list(any(),anyString(),anyInt(),anyInt(),any(),any(),any(),any(),any(),any(),any())).thenReturn(new PageImpl<>(java.util.List.of(),PageRequest.of(0,20),0));
  for(String path:new String[]{"raw-stock","raw-stock/movements","raw-receivings"})mvc.perform(get("/api/factory/"+path).param("materialId","3")).andExpect(status().isOk());
  for(String kind:new String[]{"stock","movements","receivings"})verify(service).list(null,kind,0,20,3L,null,null,null,null,null,null);
 }
 @Test void missingIdempotencyAndMalformedVersionReturnConsistentErrors() throws Exception {
  mvc.perform(post("/api/factory/raw-receivings/1/confirm").contentType("application/json").content("{\"version\":0}"))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.path").value("/api/factory/raw-receivings/1/confirm"));
  mvc.perform(post("/api/factory/raw-receivings/1/confirm").header("Idempotency-Key","confirm-key").contentType("application/json").content("{\"version\":-1}"))
    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
  verifyNoInteractions(service);
 }
 @Test void materialAndReceiptValidationRejectsInvalidFields() throws Exception {
  mvc.perform(post("/api/factory/raw-materials").contentType("application/json").content("{\"name\":\"  \",\"unit\":\"KG\",\"active\":true}"))
    .andExpect(status().isBadRequest());
  mvc.perform(post("/api/factory/raw-receivings").header("Idempotency-Key","create-key").contentType("application/json").content("{}"))
    .andExpect(status().isBadRequest());verifyNoInteractions(service);
 }
}
