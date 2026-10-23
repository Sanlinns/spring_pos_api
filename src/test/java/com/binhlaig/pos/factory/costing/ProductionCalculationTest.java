package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.production.*;
import com.binhlaig.pos.factory.receiving.ReceivingBulkSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class ProductionCalculationTest {
 ObjectMapper json=new ObjectMapper();
 ObjectNode snapshot(Object... changes){
  var input=CostingCalculatorTest.input(changes);var sheet=new CostingSheet();sheet.setId(12L);sheet.setVersion(3L);
  var item=new CostingItem();item.setSheet(sheet);item.setId(34L);item.setInputs(input);
  var result=json.createObjectNode();result.put("calculationVersion",1);result.set("inputs",json.valueToTree(input));result.set("calculation",json.valueToTree(new CostingCalculator().calculate(input)));result.set("bulk",ReceivingBulkSupport.metadata(json,item));return result;
 }
 ProductionDtos.Save request(String count,String actual,String waste,String reason){return new ProductionDtos.Save(12L,34L,3L,1L,2L,"BULK",new BigDecimal(count),actual==null?null:new BigDecimal(actual),waste==null?null:new BigDecimal(waste),reason,"FG",LocalDate.of(2026,10,23),"U Hlaing","",null);}
 @Test void weightMassBalanceAndVariance(){
  var result=ProductionCalculation.calculate(json,snapshot(),request("1","17","1.5","Sorting loss"),true);
  assertThat(result.consumed()).isEqualByComparingTo("10");assertThat(result.expected()).isEqualByComparingTo("18");assertThat(result.packageBase()).isEqualByComparingTo("0.5");assertThat(result.variance()).isEqualByComparingTo("-1");
 }
 @Test void allCountTypesScaleFromTotalPurchasedBasisRatherThanOneCarton(){
  for(String type:List.of("COUNT","BOTTLED_DRINK","PACKAGED_SNACK")){
   var result=ProductionCalculation.calculate(json,snapshot("productType",type,"containers",2,"unitsPerContainer",24,"lossKg",0,"packGrams",3,"unitName","piece"),request("1","8","0",null),true);
   assertThat(result.consumed()).isEqualByComparingTo("24");assertThat(result.expected()).isEqualByComparingTo("8");assertThat(result.variance()).isZero();
  }
 }
 @Test void ratioRoundsExpectedDownOnceAndActualOutputNeverRounds(){
  var result=ProductionCalculation.calculate(json,snapshot("containers",2,"lossKg",1,"packGrams",1000),request("1","4","1",null),true);
  assertThat(result.expected()).isEqualByComparingTo("4");
  assertThatThrownBy(()->ProductionCalculation.calculate(json,snapshot(),request("1","17.5","1.25","loss"),true)).hasMessageContaining("whole number");
 }
 @Test void draftIncompleteAllowedButInvalidProvidedValuesReject(){
  assertThat(ProductionCalculation.calculate(json,snapshot(),request("1",null,null,null),false).variance()).isNull();
  assertThatThrownBy(()->ProductionCalculation.calculate(json,snapshot(),request("1",null,null,null),true)).hasMessageContaining("required to confirm");
  assertThatThrownBy(()->ProductionCalculation.calculate(json,snapshot(),request("1","17","1.5",null),true)).hasMessageContaining("Variance reason");
  for(String waste:List.of("-1","0.0000001","100"))assertThatThrownBy(()->ProductionCalculation.calculate(json,snapshot(),request("1","17",waste,"loss"),true)).isInstanceOf(IllegalArgumentException.class);
 }
 @Test void unsupportedConversionAndTamperedStoredCalculationReject(){
  var source=snapshot();((ObjectNode)source.path("bulk")).put("baseUnit","g");assertThatThrownBy(()->ProductionCalculation.calculate(json,source,request("1","17","1.5","loss"),true)).hasMessageContaining("Unsupported production unit conversion");
  var tampered=snapshot();((ObjectNode)tampered.path("calculation").path("values")).put("saleUnits",999);
  assertThatThrownBy(()->ProductionCalculation.calculate(json,tampered,request("1","17","1.5","loss"),true)).hasMessageContaining("calculation mismatch");
 }
}
