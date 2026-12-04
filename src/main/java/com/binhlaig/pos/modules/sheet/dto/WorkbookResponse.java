package com.binhlaig.pos.modules.sheet.dto;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
public record WorkbookResponse(UUID id, String name, JsonNode data, boolean starred, Long revision, Instant createdAt, Instant updatedAt, Instant lastOpenedAt, Instant deletedAt) {}
