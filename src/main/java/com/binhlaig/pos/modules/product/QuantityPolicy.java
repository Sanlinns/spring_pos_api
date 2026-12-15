package com.binhlaig.pos.modules.product;
import java.math.*;
import java.text.Normalizer;
import java.util.Locale;
/** Quantity storage (3) is separate from money (2), cost (8), and conversion factors (8). */
public final class QuantityPolicy {
 public static final int SCALE=3;
 public static final BigDecimal MAX=new BigDecimal("9999999999.99");
 private QuantityPolicy() {}
 public static String normalize(String unit) { return unit==null ? "" : Normalizer.normalize(unit.trim(),Normalizer.Form.NFC).toLowerCase(Locale.ROOT); }
 public static boolean isPyi(String unit) { return java.util.Set.of("\u1015\u103c\u100a\u103a","pyi").contains(normalize(unit)); }
 public static boolean isViss(String unit) { return java.util.Set.of("ပိဿာ", "ပိသာ", "viss").contains(normalize(unit)); }
 public static boolean isKyattha(String unit) { return java.util.Set.of("ကျပ်သား", "kyattha").contains(normalize(unit)); }
 public static int scale(String unit) { return isPyi(unit) ? 3 : 2; }
 public static BigDecimal quantity(BigDecimal value) {
  if(value==null || value.abs().compareTo(MAX)>0 || value.stripTrailingZeros().scale()>3)
   throw new IllegalArgumentException("Quantity requires at most 3 decimals and magnitude <= 9999999999.99");
  return value.setScale(3,RoundingMode.UNNECESSARY);
 }
 public static BigDecimal quantity(BigDecimal value,String unit) {
  BigDecimal result=quantity(value);
  if(value.stripTrailingZeros().scale()>scale(unit)) throw new IllegalArgumentException("Quantity decimal precision unsupported for stock unit");
  return result;
 }
}
