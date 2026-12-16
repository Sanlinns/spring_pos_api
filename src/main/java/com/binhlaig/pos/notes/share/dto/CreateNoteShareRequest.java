package com.binhlaig.pos.notes.share.dto;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
public record CreateNoteShareRequest(JsonNode fields) {
    @JsonCreator(mode=JsonCreator.Mode.DELEGATING) public CreateNoteShareRequest {}
}
