package com.binhlaig.pos.modules.sheet.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Shared owner/guest validation. Formulas remain literal strings and are never executed here. */
final class WorkbookValidation {
 private static final Set<String> UNSAFE=Set.of("__proto__","prototype","constructor");
 private static final List<String> MAPS=List.of("rotations","alignments","fills","fonts","currencies","widths","heights");
 private static void require(boolean valid) {
  if(!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid workbook structure or formatting");
 }
 private static void safe(JsonNode node,int depth) {
  require(depth<=32);
  if(node.isObject()) node.fields().forEachRemaining(e->{require(!UNSAFE.contains(e.getKey()) && e.getKey().length()<=128);safe(e.getValue(),depth+1);});
  else if(node.isArray()) node.forEach(v->safe(v,depth+1));
  else if(node.isTextual()) require(node.textValue().length()<=32767);
 }
 private static boolean cell(String key) {return key.matches("[A-Z]([1-9][0-9]?|100)");}
 private static boolean number(JsonNode n,double min,double max) {return n.isNumber() && Double.isFinite(n.doubleValue()) && n.doubleValue()>=min && n.doubleValue()<=max;}
 private static boolean color(JsonNode n) {return n.isTextual() && (n.asText().matches("#[0-9a-fA-F]{3}([0-9a-fA-F]{3})?([0-9a-fA-F]{2})?") || Set.of("transparent","black","white","red","green","blue","yellow").contains(n.asText()));}
 private static boolean text(JsonNode n,String... values) {return n.isTextual() && Set.of(values).contains(n.asText());}
 private static boolean font(JsonNode n) {
  if(!n.isObject()) return false;
  var fields=n.fields();
  while(fields.hasNext()) {
   var e=fields.next();JsonNode v=e.getValue();
   boolean valid=switch(e.getKey()) {
    case "bold","italic","underline","strikethrough" -> v.isBoolean();
    case "size","fontSize" -> number(v,6,96);
    case "color" -> color(v);
    case "family","fontFamily" -> v.isTextual() && v.asText().matches("[A-Za-z0-9 ,_-]{1,100}");
    default -> false;
   };if(!valid) return false;
  }return true;
 }
 static void validate(JsonNode data,long maxBytes) {
  require(data!=null && data.isObject());
  if(data.toString().getBytes(StandardCharsets.UTF_8).length>maxBytes)
   throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Workbook payload too large");
  safe(data,0);
  require(text(data.path("type"),"binhlaig-sheet") && data.path("version").isIntegralNumber()
   && data.path("version").canConvertToInt() && data.path("version").intValue()==1
   && data.path("sheets").isArray() && data.path("sheets").size()>=1 && data.path("sheets").size()<=100);
  for(JsonNode sheet:data.path("sheets")) {
   require(sheet.isObject() && sheet.path("name").isTextual() && !sheet.path("name").asText().isBlank() && sheet.path("name").asText().length()<=255);
   require(sheet.path("cells").isObject());
   sheet.path("cells").fields().forEachRemaining(e->require(cell(e.getKey()) && e.getValue().isTextual() && e.getValue().textValue().length()<=32767));
   for(String field:MAPS) {
    if(!sheet.has(field)) ((ObjectNode)sheet).putObject(field);
    require(sheet.path(field).isObject());
    sheet.path(field).fields().forEachRemaining(e->{
     String key=e.getKey();JsonNode v=e.getValue();
     require(switch(field) {
      case "widths" -> key.matches("[A-Z]") && number(v,20,2000);
      case "heights" -> key.matches("([1-9][0-9]?|100)") && number(v,10,1000);
      case "rotations" -> cell(key) && v.isIntegralNumber() && number(v,-90,90);
      case "alignments" -> cell(key) && text(v,"left","center","right","justify");
      case "fills" -> cell(key) && color(v);
      case "fonts" -> cell(key) && font(v);
      // ISO currency codes plus explicit date/time and numeric presentation modes.
      case "currencies" -> cell(key) && v.isTextual() && v.asText().matches("([A-Z]{3}|none|number|percent|date|time|datetime|general)");
      default -> false;
     });
    });
   }
   for(String field:List.of("dateFormats","timeFormats","numberFormats")) {
    if(sheet.has(field)) {
     require(sheet.path(field).isObject());
     sheet.path(field).fields().forEachRemaining(e->require(cell(e.getKey()) && e.getValue().isTextual()
      && e.getValue().asText().matches("[A-Za-z0-9 /:.,%#_+()\\-]{1,64}")));
    }
   }
  }
 }
}
