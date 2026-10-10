package com.binhlaig.pos.calendar;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/calendar/entries")
@RequiredArgsConstructor
public class CalendarEntryController {
    private final CalendarEntryService service;
    @GetMapping
    public List<CalendarEntryResponse> list(Authentication auth,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.list(auth, from, to);
    }
    @GetMapping("/{id}")
    public CalendarEntryResponse get(Authentication auth, @PathVariable Long id) {
        return service.get(auth, id);
    }
    @PostMapping
    public ResponseEntity<CalendarEntryResponse> create(Authentication auth, @Valid @RequestBody CalendarEntryRequest request) {
        CalendarEntryResponse response = service.create(auth, request);
        return ResponseEntity.created(URI.create("/api/calendar/entries/" + response.id())).body(response);
    }
    @PutMapping("/{id}")
    public CalendarEntryResponse update(Authentication auth, @PathVariable Long id,
            @Valid @RequestBody CalendarEntryRequest request) {
        return service.update(auth, id, request);
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(Authentication auth, @PathVariable Long id, @RequestParam Long version) {
        service.delete(auth, id, version);
        return ResponseEntity.noContent().build();
    }
}
