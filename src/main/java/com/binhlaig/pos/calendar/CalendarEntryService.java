package com.binhlaig.pos.calendar;

import com.binhlaig.pos.auth.AccountPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;
import java.util.*;

@Service
@Validated
@RequiredArgsConstructor
@Transactional
public class CalendarEntryService {
    private final CalendarEntryRepository entries;

    private AccountPrincipal owner(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Validated account session required");
        }
        if (!(authentication.getPrincipal() instanceof AccountPrincipal principal)
                || principal.accountType() != AccountPrincipal.AccountType.USER
                || authentication.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner/admin USER account required");
        }
        return principal;
    }
    private CalendarEntry find(Long id, Long shopId) {
        return entries.findByIdAndShopId(id, shopId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Calendar entry not found"));
    }
    @Transactional(readOnly = true)
    public List<CalendarEntryResponse> list(Authentication authentication, LocalDate from, LocalDate to) {
        AccountPrincipal principal = owner(authentication);
        if (from == null || to == null || from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Require from <= to");
        }
        return entries.overlapping(principal.shopId(), from, to).stream().map(CalendarEntryResponse::from).toList();
    }
    @Transactional(readOnly = true)
    public CalendarEntryResponse get(Authentication authentication, Long id) {
        return CalendarEntryResponse.from(find(id, owner(authentication).shopId()));
    }
    public CalendarEntryResponse create(Authentication authentication, @NotNull @Valid CalendarEntryRequest request) {
        AccountPrincipal principal = owner(authentication);
        validate(request);
        return CalendarEntryResponse.from(entries.saveAndFlush(CalendarEntry.create(principal, request)));
    }
    public CalendarEntryResponse update(Authentication authentication, Long id, @NotNull @Valid CalendarEntryRequest request) {
        CalendarEntry entry = find(id, owner(authentication).shopId());
        checkVersion(entry, request.version());
        validate(request);
        entry.edit(request);
        return CalendarEntryResponse.from(entries.saveAndFlush(entry));
    }
    public void delete(Authentication authentication, Long id, Long version) {
        CalendarEntry entry = find(id, owner(authentication).shopId());
        checkVersion(entry, version);
        // Hibernate DELETE includes the loaded @Version in its WHERE clause.
        // A concurrent UPDATE therefore fails rather than deleting its newer version.
        entries.delete(entry);
        entries.flush();
    }
    private void checkVersion(CalendarEntry entry, Long version) {
        if (version == null || version < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A nonnegative version is required");
        }
        if (!Objects.equals(entry.getVersion(), version)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Calendar entry changed; reload before retrying");
        }
    }
    private void validate(CalendarEntryRequest r) {
        if (r.title() == null || r.title().strip().isBlank() || r.title().length() > 200
                || r.note() != null && r.note().length() > 10000
                || r.assignee() != null && r.assignee().length() > 200
                || r.kind() == null || r.priority() == null || r.completed() == null
                || r.date() == null || r.endDate() == null || r.endDate().isBefore(r.date())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid calendar entry fields or date range");
        }
        if (r.endTime() != null && r.time() == null
                || r.time() != null && (r.time().getSecond() != 0 || r.time().getNano() != 0)
                || r.endTime() != null && (r.endTime().getSecond() != 0 || r.endTime().getNano() != 0)
                || r.time() != null && r.endTime() != null
                && !r.endDate().atTime(r.endTime()).isAfter(r.date().atTime(r.time()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid calendar time range");
        }
    }
}
