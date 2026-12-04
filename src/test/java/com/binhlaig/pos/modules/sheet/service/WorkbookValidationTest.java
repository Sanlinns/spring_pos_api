package com.binhlaig.pos.modules.sheet.service;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class WorkbookValidationTest {
 private final ObjectMapper mapper=new ObjectMapper();
 private ObjectNode data() throws Exception {return (ObjectNode)mapper.readTree("{\"type\":\"binhlaig-sheet\",\"version\":1,\"sheets\":[{\"name\":\"Sheet 1\",\"cells\":{\"A1\":\"=SUM(B1:B3)\"}}]}");}
 private ObjectNode sheet(ObjectNode root) {return (ObjectNode)root.path("sheets").get(0);}
 @Test void normalizesFormattingAndPreservesFormulasAndDates() throws Exception {
  var d=data();var s=sheet(d);s.putObject("currencies").put("A1","date");s.putObject("dateFormats").put("A1","yyyy-MM-dd");
  s.putObject("fonts").putObject("A1").put("bold",true).put("size",14).put("color","#ff0000");
  WorkbookValidation.validate(d,5242880);assertThat(s.path("rotations").isObject()).isTrue();
  assertThat(s.path("cells").path("A1").asText()).isEqualTo("=SUM(B1:B3)");assertThat(s.path("dateFormats").path("A1").asText()).isEqualTo("yyyy-MM-dd");
 }
 @Test void rejectsAddressesValuesAndUnsafeKeys() throws Exception {
  for(String address:new String[]{"AA1","A0","A101","a1","__proto__","constructor"}) {
   var d=data();((ObjectNode)sheet(d).path("cells")).put(address,"x");assertThatThrownBy(()->WorkbookValidation.validate(d,5242880)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  }
  var d=data();((ObjectNode)sheet(d).path("cells")).put("A2",4);assertThatThrownBy(()->WorkbookValidation.validate(d,5242880)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
 }
 @Test void rejectsMalformedFormattingAndLargeValues() throws Exception {
  for(String field:new String[]{"rotations","alignments","fills","fonts","currencies","widths","heights"}) {
   var d=data();sheet(d).putObject(field).put("A1","unsafe value");assertThatThrownBy(()->WorkbookValidation.validate(d,5242880)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  }
  var d=data();assertThatThrownBy(()->WorkbookValidation.validate(d,5)).isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(413));
  ((ObjectNode)sheet(d).path("cells")).put("A2","x".repeat(32768));assertThatThrownBy(()->WorkbookValidation.validate(d,5242880)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
 }
}
