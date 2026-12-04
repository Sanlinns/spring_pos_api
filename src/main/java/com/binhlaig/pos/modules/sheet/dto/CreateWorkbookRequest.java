package com.binhlaig.pos.modules.sheet.dto;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;
public record CreateWorkbookRequest(@NotBlank @Size(max=255) String name, @NotNull JsonNode data) {}
