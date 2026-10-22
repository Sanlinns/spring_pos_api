package com.binhlaig.pos.factory.rawmaterial;

import com.binhlaig.pos.common.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RawReceivingBatchControllerTest {
 RawReceivingBatchService service=mock(RawReceivingBatchService.class);
 MockMvc mvc=MockMvcBuilders.standaloneSetup(new RawReceivingBatchController(service)).setControllerAdvice(new RawMaterialExceptionHandler(),new GlobalExceptionHandler()).build();
 @Test void confirmBindsExplicitItemVersionsAndIdempotencyKey() throws Exception {
  when(service.transition(any(),eq(5L),eq("confirm-test-key"),any(),eq(true))).thenReturn(new ObjectMapper().readTree("{\"id\":5,\"version\":7}"));
  mvc.perform(post("/api/factory/raw-receiving-batches/5/confirm").header("Idempotency-Key","confirm-test-key").contentType("application/json").content("{\"batchVersion\":0,\"items\":[{\"receivingId\":8,\"version\":0}]}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(7));
  verify(service).transition(null,5L,"confirm-test-key",new RawReceivingBatchDtos.Selection(0L,java.util.List.of(new RawReceivingBatchDtos.ItemVersion(8L,0L))),true);
 }
 @Test void invalidNestedItemAndMissingHeaderCannotReachService() throws Exception {
  mvc.perform(post("/api/factory/raw-receiving-batches/5/confirm").header("Idempotency-Key","confirm-test-key").contentType("application/json").content("{\"batchVersion\":0,\"items\":[{\"receivingId\":8,\"version\":-1}]}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
  mvc.perform(post("/api/factory/raw-receiving-batches/5/cancel").contentType("application/json").content("{\"batchVersion\":0,\"items\":[]}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.path").value("/api/factory/raw-receiving-batches/5/cancel"));verifyNoInteractions(service);
 }
}
