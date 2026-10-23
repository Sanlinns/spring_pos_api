package com.binhlaig.pos.factory.costing;

import com.binhlaig.pos.factory.receiving.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class ReceivingBulkSupportTest {
 final ObjectMapper json=new ObjectMapper();
 CostingItem item(Object... changes) {
  var sheet=new CostingSheet();sheet.setId(12L);sheet.setVersion(7L);
  var item=new CostingItem();item.setId(34L);item.setSheet(sheet);
  item.setInputs(CostingCalculatorTest.input(changes));item.setOriginalImageStorageKey("original");return item;
 }
 @Test void measuredPurchaseBasisAndRealPhotoVersion() {
  for(String type:List.of("WEIGHT","VOLUME")) {
   var b=ReceivingBulkSupport.metadata(json,item("productType",type,"weightKg",20,"containers",2,"purchase",60000));
   assertThat(b.path("quantityPerPackage").asText()).isEqualTo("10");
   assertThat(b.path("purchaseCostPerPackage").asText()).isEqualTo("30000");
   assertThat(b.path("originalPhotoUrl").asText()).isEqualTo("/api/factory/costings/12/items/34/images/ORIGINAL?v=7");
   assertThat(b.path("baseUnit").asText()).isEqualTo(type.equals("WEIGHT")?"kg":"L");
   var container=ReceivingBulkSupport.metadata(json,item("productType",type,"weightKg",20,"containers",2,"purchase",30000,"purchasePriceMode","container"));
   assertThat(container.path("purchaseCostPerPackage").asText()).isEqualTo("30000");
  }
 }
 @Test void countProductsUseContainerContentsAndPriceMode() {
  for(String type:List.of("COUNT","BOTTLED_DRINK","PACKAGED_SNACK")) {
   for(String mode:List.of("total","container")) {
    var b=ReceivingBulkSupport.metadata(json,item("productType",type,"containers",3,"unitsPerContainer",24,"containerName","carton","unitName","bottle","purchasePriceMode",mode,"purchase",90000));
    assertThat(b.path("quantityPerPackage").asText()).isEqualTo("24");
    assertThat(b.path("packageUnit").asText()).isEqualTo("carton");
    assertThat(b.path("baseUnit").asText()).isEqualTo("bottle");
    assertThat(b.path("purchaseCostPerPackage").asText()).isEqualTo(mode.equals("total")?"30000":"90000");
   }
  }
 }
 @Test void exactDecimalAndPlainFormattingAndInvalidCounts() {
  var b=ReceivingBulkSupport.metadata(json,item("weightKg",new BigDecimal("1.25"),"containers",2));
  assertThat(b.path("quantityPerPackage").asText()).isEqualTo("0.625");
  assertThat(ReceivingBulkSupport.total(new BigDecimal("5"),b,"quantityPerPackage")).isEqualByComparingTo("3.125");
  assertThat(ReceivingBulkSupport.plain(new BigDecimal("1E+12"))).isEqualTo("1000000000000");
  assertThatThrownBy(()->ReceivingBulkSupport.metadata(json,item("containers",3))).hasMessageContaining("exact within 6 decimals");
  for(String value:List.of("0","-1","1.5","1000000000000","1E+30"))
   assertThatThrownBy(()->ReceivingBulkSupport.count(new BigDecimal(value))).isInstanceOf(IllegalArgumentException.class);
  assertThat(ReceivingBulkSupport.count(new BigDecimal("999999999999"))).isEqualByComparingTo("999999999999");
 }
 @Test void conditionalRequestValidationPreservesFinishedContract() {
  try(var factory=jakarta.validation.Validation.buildDefaultValidatorFactory()) {
   var validator=factory.getValidator();
   var bulk=new ReceivingDtos.Save(12L,34L,0L,null,null,null,"a",1L,2L,java.time.LocalDate.now(),null,"",ReceivingDtos.StockKind.BULK,new BigDecimal("5"));
   assertThat(validator.validate(bulk)).isEmpty();
   var legacy=new ReceivingDtos.Save(12L,34L,0L,null,null,null,"a",1L,2L,java.time.LocalDate.now(),null,"");
   assertThat(validator.validate(legacy)).isNotEmpty();
  }
 }
}
