package com.binhlaig.pos.calendar;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.*;

public record CalendarEntryResponse(
        Long id, String title, String note, CalendarEntryKind kind, CalendarEntryPriority priority,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd") LocalDate date,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd") LocalDate endDate,
        @JsonFormat(pattern = "HH:mm") LocalTime time,
        @JsonFormat(pattern = "HH:mm") LocalTime endTime,
        String assignee, boolean completed, Long version,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant createdAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt) {
    static CalendarEntryResponse from(CalendarEntry e) {
        return new CalendarEntryResponse(e.getId(), e.getTitle(), e.getNote(), e.getKind(), e.getPriority(),
                e.getDate(), e.getEndDate(), e.getTime(), e.getEndTime(), e.getAssignee(),
                e.isCompleted(), e.getVersion(), e.getCreatedAt(), e.getUpdatedAt());
    }
}
