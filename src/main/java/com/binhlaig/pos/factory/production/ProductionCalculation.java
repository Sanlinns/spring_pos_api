package com.binhlaig.pos.factory.production;

import com.binhlaig.pos.factory.costing.*;
import com.binhlaig.pos.factory.receiving.ReceivingBulkSupport;
import com.fasterxml.jackson.databind.*;
import java.math.*;

/** Inventory conversion uses the immutable received purchase basis, never client totals. */
public final class ProductionCalculation {
 private ProductionCalculation() {}
 public record Result(BigDecimal consumed,BigDecimal expected,BigDecimal packageBase,BigDecimal variance) {}
 public static Result calculate(ObjectMapper json,JsonNode snapshot,ProductionDtos.Save r,boolean confirm) {
  CostingInput input;
  try {input=json.treeToValue(snapshot.path("inputs"),CostingInput.class);}
  catch(Exception e){throw new IllegalArgumentException("Invalid stored production source",e);}
  var calculation=new CostingCalculator().calculate(input);
  if(!calculation.ready() || snapshot.path("calculationVersion").asInt()!=CostingCalculator.VERSION)
   throw new IllegalArgumentException("Supported complete Costing snapshot required");
  JsonNode stored=snapshot.path("calculation").path("values");
  for(var entry:calculation.values().entrySet()) {
   var value=entry.getValue();var old=stored.path(entry.getKey());
   if(value==null?!old.isNull():!old.isNumber() || value.compareTo(old.decimalValue())!=0)
    throw new IllegalArgumentException("Costing source calculation mismatch");
  }
  var bulk=snapshot.path("bulk");
  if(bulk.path("contractVersion").asInt()!=1)throw new IllegalArgumentException("Supported bulk snapshot required");
  boolean measured=input.productType()==CostingInput.ProductType.WEIGHT || input.productType()==CostingInput.ProductType.VOLUME;
  String unit=measured?(input.productType()==CostingInput.ProductType.WEIGHT?"kg":"L"):
   input.unitName()==null || input.unitName().isBlank()?"unit":input.unitName().strip();
  if(!unit.equals(bulk.path("baseUnit").asText()))throw new IllegalArgumentException("Unsupported production unit conversion");
  var count=ReceivingBulkSupport.count(r.bulkPackageCount());
  var consumed=ReceivingBulkSupport.total(count,bulk,"quantityPerPackage");
  var basis=measured?input.weightKg():input.containers().multiply(input.unitsPerContainer());
  var expected=consumed.multiply(calculation.values().get("saleUnits")).divide(basis,0,RoundingMode.FLOOR);
  if(expected.compareTo(BigDecimal.TEN.pow(24))>=0)throw new IllegalArgumentException("Expected output exceeds supported range");
  var pack=measured?input.packGrams().movePointLeft(3):input.packGrams();
  decimal(pack,false);var actual=r.actualOutputQuantity();var waste=r.actualWasteQuantity();
  if(actual!=null && (actual.signum()<=0 || actual.stripTrailingZeros().scale()>0 || actual.compareTo(BigDecimal.TEN.pow(24))>=0))
   throw new IllegalArgumentException("Actual output must be a positive whole number, max 24 digits");
  if(waste!=null)decimal(waste,true);
  if(confirm && (actual==null || waste==null))throw new IllegalArgumentException("Actual output and waste are required to confirm");
  if(actual!=null && actual.multiply(pack).compareTo(consumed)>0 || waste!=null && waste.compareTo(consumed)>0)
   throw new IllegalArgumentException("Output or waste exceeds consumed quantity");
  if(actual!=null && waste!=null && actual.multiply(pack).add(waste).compareTo(consumed)!=0)
   throw new IllegalArgumentException("Output package quantity plus waste must equal consumed base quantity");
  BigDecimal variance=actual==null?null:actual.subtract(expected);
  if(variance!=null && variance.signum()!=0 && (r.varianceReason()==null || r.varianceReason().isBlank()))
   throw new IllegalArgumentException("Variance reason required");
  return new Result(consumed,expected,pack,variance);
 }
 private static void decimal(BigDecimal n,boolean zero) {
  if(n==null || n.signum()<0 || !zero && n.signum()==0 || n.stripTrailingZeros().scale()>6 || n.compareTo(BigDecimal.TEN.pow(30))>=0)
   throw new IllegalArgumentException("Base quantity must be nonnegative, below 1e30, max 6 decimals");
 }
}
