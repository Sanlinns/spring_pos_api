package com.binhlaig.pos.calendar;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import java.time.*;

public record CalendarEntryRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 10000) String note,
        @NotNull CalendarEntryKind kind,
        @NotNull CalendarEntryPriority priority,
        @NotNull @JsonFormat(pattern = "uuuu-MM-dd", lenient = com.fasterxml.jackson.annotation.OptBoolean.FALSE) LocalDate date,
        @NotNull @JsonFormat(pattern = "uuuu-MM-dd", lenient = com.fasterxml.jackson.annotation.OptBoolean.FALSE) LocalDate endDate,
        @JsonFormat(pattern = "HH:mm", lenient = com.fasterxml.jackson.annotation.OptBoolean.FALSE) LocalTime time,
        @JsonFormat(pattern = "HH:mm", lenient = com.fasterxml.jackson.annotation.OptBoolean.FALSE) LocalTime endTime,
        @Size(max = 200) String assignee,
        @NotNull Boolean completed,
        @PositiveOrZero Long version) {
}
