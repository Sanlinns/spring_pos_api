package com.binhlaig.pos.calendar;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.*;
import com.binhlaig.pos.auth.jwt.JwtAuthFilter;
import com.binhlaig.pos.auth.session.SessionService;
import com.binhlaig.pos.config.SecurityConfig;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.LocalDate;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CalendarEntryController.class)
@Import({SecurityConfig.class, JwtAuthFilter.class, CalendarEntryService.class})
class CalendarEntrySecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean CalendarEntryRepository entries;
    @MockitoBean JwtService jwt;
    @MockitoBean UserRepository users;
    @MockitoBean StaffRepository staff;
    @MockitoBean ShopRepository shops;
    @MockitoBean AdminUserRepository admins;
    @MockitoBean SessionService sessions;

    @Test void anonymousAndInvalidTokenReceiveJson401() throws Exception {
        mvc.perform(get("/api/calendar/entries?from=2026-10-10&to=2026-10-10"))
                .andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        mvc.perform(get("/api/calendar/entries/1").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("INVALID_TOKEN"));
        verifyNoInteractions(entries);
    }
    @Test void realSecurityChainAllowsOnlyValidatedOwnerUser() throws Exception {
        when(entries.overlapping(10L, LocalDate.of(2026,10,10), LocalDate.of(2026,10,10))).thenReturn(List.of());
        mvc.perform(get("/api/calendar/entries?from=2026-10-10&to=2026-10-10")
                .with(authentication(CalendarEntryApiTest.account(AccountPrincipal.AccountType.USER,10L,"ROLE_ADMIN"))))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        for (var denied : List.of(
                CalendarEntryApiTest.account(AccountPrincipal.AccountType.STAFF,10L,"ROLE_ADMIN"),
                CalendarEntryApiTest.account(AccountPrincipal.AccountType.USER,10L,"ROLE_CASHIER"),
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("super",null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))) {
            mvc.perform(get("/api/calendar/entries?from=2026-10-10&to=2026-10-10").with(authentication(denied)))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("FORBIDDEN"));
        }
        verify(entries, times(1)).overlapping(10L, LocalDate.of(2026,10,10), LocalDate.of(2026,10,10));
        verifyNoMoreInteractions(entries);
    }
}
