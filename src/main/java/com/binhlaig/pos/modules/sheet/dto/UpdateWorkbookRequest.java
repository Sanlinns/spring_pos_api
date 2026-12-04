package com.binhlaig.pos.modules.sheet.dto;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
public record UpdateWorkbookRequest(@NotNull @PositiveOrZero Long revision, @NotNull JsonNode data) {}
