package com.binhlaig.pos.modules.sheet.dto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
public class SharedWorkbookUpdateRequest {
 @NotNull @PositiveOrZero public Long revision;
 @NotNull public JsonNode data;
 @com.fasterxml.jackson.annotation.JsonSetter("revision") public void revision(JsonNode value) {
  if(!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0)
   throw new IllegalArgumentException("Revision must be a nonnegative integer");
  revision=value.longValue();
 }
 @JsonAnySetter public void unknown(String key, JsonNode value) {throw new IllegalArgumentException("Unsupported guest save field");}
}
