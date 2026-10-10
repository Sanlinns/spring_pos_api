package com.binhlaig.pos.calendar;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.common.GlobalExceptionHandler;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CalendarEntryApiTest {
    CalendarEntryRepository repository;
    CalendarEntryService service;
    MockMvc mvc;
    Authentication owner = account(AccountPrincipal.AccountType.USER, 10L, "ROLE_ADMIN");
    static Authentication account(AccountPrincipal.AccountType type, Long shop, String role) {
        return new UsernamePasswordAuthenticationToken(
                new AccountPrincipal(type, 7L, shop, UUID.randomUUID()), null,
                List.of(new SimpleGrantedAuthority(role)));
    }
    String body = """
        {"title":" Delivery ","note":"Boxes","kind":"DELIVERY","priority":"NORMAL",
         "date":"2026-10-10","endDate":"2026-10-11","time":null,"endTime":null,
         "assignee":"Display only","completed":false}
        """;
    @BeforeEach void setup() {
        repository = mock(CalendarEntryRepository.class);
        service = new CalendarEntryService(repository);
        mvc = MockMvcBuilders.standaloneSetup(new CalendarEntryController(service))
                .setControllerAdvice(new CalendarEntryExceptionHandler(), new GlobalExceptionHandler()).build();
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
            CalendarEntry e = invocation.getArgument(0);
            var id = CalendarEntry.class.getDeclaredField("id"); id.setAccessible(true); id.set(e, 1L);
            var version = CalendarEntry.class.getDeclaredField("version"); version.setAccessible(true);
            version.set(e, e.getVersion() == null ? 0L : e.getVersion() + 1);
            if (e.getCreatedAt() == null) e.inserted(); else e.updated();
            when(repository.findByIdAndShopId(1L, 10L)).thenReturn(Optional.of(e));
            return e;
        });
    }
    @Test void crudAndCreatorIdentity() throws Exception {
        mvc.perform(post("/api/calendar/entries").principal(owner).contentType("application/json")
                        .content(body.replace("\"title\"", "\"shopId\":99,\"creatorAccountId\":99,\"title\"")))
                .andExpect(status().isCreated()).andExpect(header().string("Location", "/api/calendar/entries/1"))
                .andExpect(jsonPath("$.title").value("Delivery")).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.date").value("2026-10-10"))
                .andExpect(jsonPath("$.createdAt").isString()).andExpect(jsonPath("$.shopId").doesNotExist());
        CalendarEntry e = repository.findByIdAndShopId(1L, 10L).orElseThrow();
        assertThat(e.getShopId()).isEqualTo(10L);
        assertThat(e.getCreatorAccountId()).isEqualTo(7L);
        assertThat(e.getCreatorAccountType()).isEqualTo(AccountPrincipal.AccountType.USER);
        mvc.perform(get("/api/calendar/entries/1").principal(owner)).andExpect(status().isOk());
        mvc.perform(put("/api/calendar/entries/1").principal(owner).contentType("application/json")
                .content(body.replace("\"completed\":false", "\"completed\":true,\"version\":0")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completed").value(true))
                .andExpect(jsonPath("$.version").value(1));
        assertThat(e.getCreatorAccountId()).isEqualTo(7L);
        mvc.perform(delete("/api/calendar/entries/1?version=1").principal(owner)).andExpect(status().isNoContent());
        verify(repository).delete(e); verify(repository).flush();
    }
    @Test void rangeIsRequiredInclusiveAndUnpaginated() throws Exception {
        when(repository.overlapping(10L, LocalDate.parse("2026-10-10"), LocalDate.parse("2026-10-10")))
                .thenReturn(List.of());
        mvc.perform(get("/api/calendar/entries?from=2026-10-10&to=2026-10-10").principal(owner))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verify(repository).overlapping(10L, LocalDate.parse("2026-10-10"), LocalDate.parse("2026-10-10"));
        for (String query : List.of("", "?from=2026-10-10", "?from=bad&to=2026-10-10",
                "?from=2026-10-11&to=2026-10-10")) {
            mvc.perform(get("/api/calendar/entries" + query).principal(owner)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").exists());
        }
    }
    @Test void rejectsStaffCashierSuperAdminAndUnauthenticated() throws Exception {
        for (Authentication denied : List.of(account(AccountPrincipal.AccountType.STAFF, 10L, "ROLE_ADMIN"),
                account(AccountPrincipal.AccountType.USER, 10L, "ROLE_CASHIER"),
                new UsernamePasswordAuthenticationToken("super", null,
                        List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))) {
            mvc.perform(get("/api/calendar/entries/1").principal(denied)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/calendar/entries/1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(repository);
    }
    @Test void crossShopReadUpdateDeleteReturn404() throws Exception {
        when(repository.findByIdAndShopId(1L, 20L)).thenReturn(Optional.empty());
        Authentication other = account(AccountPrincipal.AccountType.USER, 20L, "ROLE_ADMIN");
        mvc.perform(get("/api/calendar/entries/1").principal(other)).andExpect(status().isNotFound());
        mvc.perform(put("/api/calendar/entries/1").principal(other).contentType("application/json")
                .content(body.replace("\"completed\":false", "\"completed\":false,\"version\":0")))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/calendar/entries/1?version=0").principal(other)).andExpect(status().isNotFound());
        verify(repository, never()).delete(any()); verify(repository, never()).saveAndFlush(any());
    }
    @Test void invalidFieldsDatesEnumsAndTimeCombinations() throws Exception {
        for (String invalid : List.of(
                body.replace(" Delivery ", "   "), body.replace(" Delivery ", "x".repeat(201)),
                body.replace("Boxes", "x".repeat(10001)), body.replace("Display only", "x".repeat(201)),
                body.replace("DELIVERY", "OTHER"), body.replace("NORMAL", "URGENT"),
                body.replace("2026-10-10", "2026-02-30"), body.replace("2026-10-11", "2026-10-09"),
                body.replace("\"endTime\":null", "\"endTime\":\"10:00\""),
                body.replace("\"time\":null", "\"time\":\"24:00\""),
                body.replace("\"time\":null", "\"time\":\"09:00:01\""),
                body.replace("2026-10-11", "2026-10-10")
                        .replace("\"time\":null", "\"time\":\"10:00\"")
                        .replace("\"endTime\":null", "\"endTime\":\"10:00\""))) {
            mvc.perform(post("/api/calendar/entries").principal(owner).contentType("application/json")
                    .content(invalid)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        }
        verify(repository, never()).saveAndFlush(any());
    }
    @Test void allDayStartOnlyAndOvernightAreAccepted() throws Exception {
        for (String valid : List.of(body, body.replace("\"time\":null", "\"time\":\"22:00\""),
                body.replace("\"time\":null", "\"time\":\"22:00\"")
                        .replace("\"endTime\":null", "\"endTime\":\"06:00\""))) {
            mvc.perform(post("/api/calendar/entries").principal(owner).contentType("application/json")
                    .content(valid)).andExpect(status().isCreated());
        }
    }
    @Test void missingStaleAndConcurrentVersions() throws Exception {
        mvc.perform(post("/api/calendar/entries").principal(owner).contentType("application/json").content(body))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/calendar/entries/1").principal(owner).contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/calendar/entries/1").principal(owner)).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/calendar/entries/1?version=-1").principal(owner)).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/calendar/entries/1?version=9").principal(owner)).andExpect(status().isConflict());
        mvc.perform(put("/api/calendar/entries/1").principal(owner).contentType("application/json")
                .content(body.replace("\"completed\":false", "\"completed\":false,\"version\":9")))
                .andExpect(status().isConflict());
        doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(CalendarEntry.class, 1L))
                .when(repository).flush();
        mvc.perform(delete("/api/calendar/entries/1?version=0").principal(owner)).andExpect(status().isConflict());
        doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(CalendarEntry.class, 1L))
                .when(repository).saveAndFlush(any());
        mvc.perform(put("/api/calendar/entries/1").principal(owner).contentType("application/json")
                .content(body.replace("\"completed\":false", "\"completed\":false,\"version\":0")))
                .andExpect(status().isConflict());
    }
}
