package com.binhlaig.pos.modules.sheet.dto;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/** Presence flags distinguish omission from explicit null; integer JSON types are enforced. */
public class ShareMutationRequest {
 public SharePermission permission;
 public Integer expiresInDays;
 public Boolean enabled;
 @com.fasterxml.jackson.annotation.JsonIgnore public boolean hasPermission, hasExpiration, hasEnabled;
 @com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String key,JsonNode value) {invalid();}
 private static void invalid() { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid share settings"); }
 @JsonSetter("permission") public void permission(JsonNode value) {
  hasPermission=true;
  if (!value.isTextual()) invalid();
  try { permission=SharePermission.valueOf(value.asText()); } catch(IllegalArgumentException ex) { invalid(); }
 }
 @JsonSetter("expiresInDays") public void expiration(JsonNode value) {
  hasExpiration=true;
  if(value.isNull()) {expiresInDays=null;return;}
  if(!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<1 || value.intValue()>365) invalid();
  expiresInDays=value.intValue();
 }
 @JsonSetter("enabled") public void enabled(JsonNode value) {
  hasEnabled=true;if(!value.isBoolean()) invalid();enabled=value.booleanValue();
 }
}
