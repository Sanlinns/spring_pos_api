package com.binhlaig.pos.modules.product;
import java.math.BigDecimal;
/** Explicit eight-can convention; never inferred from a product unit alone. */
public record PyiSaleConversion(String baseUnit, String saleUnit, String displayUnitName,
                               BigDecimal unitsPerBase, BigDecimal stockQuantityPerSaleUnit) {
 public static final BigDecimal UNITS_PER_BASE = new BigDecimal("8");
 public static final BigDecimal STOCK_PER_UNIT = new BigDecimal("0.125");
 public static final String LABEL = "\u1014\u102d\u102f\u1037\u1006\u102e\u1018\u1030\u1038";
 public static PyiSaleConversion of(String unit) {
  return new PyiSaleConversion(unit,"CUP",LABEL,UNITS_PER_BASE,STOCK_PER_UNIT);
 }
}
