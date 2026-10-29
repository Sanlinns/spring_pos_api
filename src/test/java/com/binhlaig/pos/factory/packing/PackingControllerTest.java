package com.binhlaig.pos.factory.packing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.Map;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PackingControllerTest {
 final PackingService service=mock(PackingService.class);
 final MockMvc mvc=MockMvcBuilders.standaloneSetup(new PackingController(service)).setControllerAdvice(new PackingExceptionHandler()).build();
 @Test void missingIdempotencyHeaderIsRejectedBeforeMutation() throws Exception {
  mvc.perform(post("/api/factory/orders").contentType("application/json").content("{}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  verifyNoInteractions(service);
 }
 @Test void staleAndShortageConflictsExposeStableMachineReadableDetails() throws Exception {
  var id=UUID.randomUUID();
  when(service.transition(any(),eq(id),eq("confirm"),eq("packing-key"),any())).thenThrow(new PackingService.Conflict("STOCK_SHORTAGE",Map.of("availableQuantity","2","requestedQuantity","3")));
  mvc.perform(post("/api/factory/orders/"+id+"/confirm").header("Idempotency-Key","packing-key").contentType("application/json").content("{\"version\":0}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOCK_SHORTAGE")).andExpect(jsonPath("$.details.availableQuantity").value("2"));
  when(service.update(any(),eq(id),any())).thenThrow(new PackingService.Conflict("STALE_VERSION",Map.of("currentVersion",3)));
  mvc.perform(put("/api/factory/orders/"+id).contentType("application/json").content("{\"version\":1}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION")).andExpect(jsonPath("$.details.currentVersion").value(3));
 }
 @Test void priceChangesKeepDecimalsAsStringsInConflictDialog() throws Exception {
  when(service.create(any(),eq("packing-key"),any())).thenThrow(new PackingService.Conflict("PRICE_CHANGED",Map.of("current",new ObjectMapper().readTree("{\"unitPrice\":\"123.456789\",\"pricingVersion\":4}"))));
  mvc.perform(post("/api/factory/orders").header("Idempotency-Key","packing-key").contentType("application/json").content("{}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRICE_CHANGED")).andExpect(jsonPath("$.details.current.unitPrice").value("123.456789"));
 }

 @Test void deleteReturnsJsonAndPreservesConflictDetails() throws Exception {
  var id=UUID.randomUUID();
  when(service.delete(any(),eq(id),any())).thenReturn(new ObjectMapper().readTree("{\"deleted\":true,\"version\":1}"));
  mvc.perform(delete("/api/factory/orders/"+id).contentType("application/json").content("{\"version\":0}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true));
  when(service.delete(any(),eq(id),any())).thenThrow(new PackingService.Conflict("STALE_VERSION",Map.of("currentVersion",2)));
  mvc.perform(delete("/api/factory/orders/"+id).contentType("application/json").content("{\"version\":0}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
 }
 @Test void malformedDeleteCannotReachService() throws Exception {
  mvc.perform(delete("/api/factory/orders/not-a-uuid").contentType("application/json").content("{}"))
   .andExpect(status().isBadRequest());verifyNoInteractions(service);
 }
}
