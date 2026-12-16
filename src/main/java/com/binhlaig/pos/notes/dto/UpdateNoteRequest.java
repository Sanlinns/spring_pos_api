package com.binhlaig.pos.notes.dto;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
/** Retains JSON types and distinguishes omitted fields from explicit nulls. */
public record UpdateNoteRequest(JsonNode fields) {
 @JsonCreator(mode=JsonCreator.Mode.DELEGATING) public UpdateNoteRequest {}
}
