package com.binhlaig.pos.factory.dispatch;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.Map;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

class DispatchControllerTest {
    final DispatchService service=mock(DispatchService.class);
    final MockMvc mvc=MockMvcBuilders.standaloneSetup(new DispatchController(service)).setControllerAdvice(new DispatchExceptionHandler()).build();

    @Test void mutationsRequireIdempotencyHeaders() throws Exception {
        var id=UUID.randomUUID();
        for(String path:new String[]{"","/"+id+"/confirm","/"+id+"/cancel"})
            mvc.perform(post("/api/factory/dispatches"+path).contentType("application/json").content("{}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(service);
    }
    @Test void staleFulfillmentConflictIsMachineReadable() throws Exception {
        var id=UUID.randomUUID();
        when(service.transition(any(),eq(id),eq("confirm"),eq("dispatch-key"),any()))
                .thenThrow(new DispatchService.Conflict("STALE_FULFILLMENT_REVISION",Map.of("currentVersion",2)));
        mvc.perform(post("/api/factory/dispatches/"+id+"/confirm").header("Idempotency-Key","dispatch-key")
                .contentType("application/json").content("{\"version\":0,\"orderVersion\":1,\"fulfillmentRevision\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_FULFILLMENT_REVISION"))
                .andExpect(jsonPath("$.details.currentVersion").value(2));
    }
    @Test void sourceAndListRoutesAreUnambiguousAndFilterTenantDataInService() throws Exception {
        var order=UUID.randomUUID();when(service.source(any(),eq(order))).thenReturn(new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("fulfillmentStatus","PARTIALLY_DISPATCHED"));
        mvc.perform(get("/api/factory/dispatches/sources/"+order)).andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("PARTIALLY_DISPATCHED"));
        mvc.perform(get("/api/factory/dispatches/sources").param("page","0").param("size","20").param("barcode","FC-1-2").param("from","2026-10-27"))
                .andExpect(status().isOk());
        verify(service).list(any(),argThat(f->f.size()==20&&"FC-1-2".equals(f.barcode())&&java.time.LocalDate.of(2026,10,27).equals(f.from())),eq(true));
    }
    @Test void invalidVersionAndOverDispatchHaveClearConflicts() throws Exception {
        var id=UUID.randomUUID();
        when(service.update(any(),eq(id),any())).thenThrow(new DispatchService.Conflict("OVER_DISPATCH",Map.of("remainingQuantity","9007199254740993")));
        mvc.perform(put("/api/factory/dispatches/"+id).contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.details.remainingQuantity").value("9007199254740993"));
    }
    @Test void exactWholeCountsAndRemainingReservationChecks(){
        assertThat(DispatchService.quantity(new java.math.BigDecimal("9007199254740993"))).isEqualByComparingTo("9007199254740993");
        for(String value:new String[]{"0","-1","1.1","1000000000000000000000000"})
            assertThatThrownBy(()->DispatchService.quantity(new java.math.BigDecimal(value))).isInstanceOf(IllegalArgumentException.class);
        var progress=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("orderLineReference","1:1:1:1:A").put("remainingToDispatchQuantity","5").put("outstandingReservedQuantity","3");
        assertThatThrownBy(()->DispatchService.validateRemaining(progress,new java.math.BigDecimal("6"))).hasMessageContaining("OVER_DISPATCH");
        assertThatThrownBy(()->DispatchService.validateRemaining(progress,new java.math.BigDecimal("4"))).hasMessageContaining("RESERVATION_SHORTAGE");
        DispatchService.validateRemaining(progress,new java.math.BigDecimal("3"));
    }
}
