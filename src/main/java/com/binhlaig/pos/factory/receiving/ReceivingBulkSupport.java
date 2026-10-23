package com.binhlaig.pos.factory.receiving;

import com.binhlaig.pos.factory.costing.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.*;

/** Purchase basis only: production loss and finished pack size never enter bulk stock. */
public final class ReceivingBulkSupport {
    private ReceivingBulkSupport() {}
    public static String plain(BigDecimal n) {
        if(n.scale()>6) n=n.setScale(6,RoundingMode.UNNECESSARY);
        return n.stripTrailingZeros().toPlainString();
    }
    public static BigDecimal count(BigDecimal n) {
        if(n==null || n.signum()<=0 || n.stripTrailingZeros().scale()>0 || n.compareTo(BigDecimal.TEN.pow(12))>=0)
            throw new IllegalArgumentException("Bulk package count must be a positive whole number, max 12 digits");
        return n.setScale(0);
    }
    public static BigDecimal total(BigDecimal count,JsonNode metadata,String field) {
        BigDecimal total=count.multiply(new BigDecimal(metadata.path(field).asText()));
        if(total.signum()<0 || total.compareTo(BigDecimal.TEN.pow(30))>=0 || total.stripTrailingZeros().scale()>6)
            throw new IllegalArgumentException("Bulk total exceeds supported precision");
        return total;
    }
    public static ObjectNode metadata(ObjectMapper json,CostingItem item) {
        var i=item.getInputs();
        boolean measured=i.productType()==CostingInput.ProductType.WEIGHT || i.productType()==CostingInput.ProductType.VOLUME;
        // weightKg is the TOTAL kg/L in the purchase calculation, including container mode.
        // When no containers are recorded, the purchase calculation itself is one original package.
        BigDecimal containers=i.containers()==null?BigDecimal.ONE:i.containers();
        BigDecimal quantity=measured?divide(i.weightKg(),containers):i.unitsPerContainer();
        BigDecimal price=i.purchasePriceMode()==CostingInput.PurchasePriceMode.container?i.purchase():divide(i.purchase(),containers);
        if(quantity==null || quantity.signum()<=0 || price==null || price.signum()<0)
            throw new IllegalArgumentException("Complete bulk purchase basis required");
        ObjectNode b=json.createObjectNode();
        b.put("contractVersion",1);
        b.put("packageUnit",label(i.containerName(),"မူလအထုပ်"));
        b.put("quantityPerPackage",plain(quantity));
        b.put("baseUnit",measured?(i.productType()==CostingInput.ProductType.WEIGHT?"kg":"L"):label(i.unitName(),"unit"));
        b.put("purchaseCostPerPackage",plain(price));
        b.put("originalPhotoUrl",item.getOriginalImageStorageKey()==null?null:"/api/factory/costings/"+item.getSheet().getId()+"/items/"+item.getId()+"/images/ORIGINAL?v="+item.getSheet().getVersion());
        return b;
    }
    private static String label(String value,String fallback) {return value==null || value.isBlank()?fallback:value.strip();}
    private static BigDecimal divide(BigDecimal numerator,BigDecimal denominator) {
        if(numerator==null || denominator==null || denominator.signum()<=0)
            throw new IllegalArgumentException("Complete bulk purchase basis required");
        try {return numerator.divide(denominator,6,RoundingMode.UNNECESSARY).stripTrailingZeros();}
        catch(ArithmeticException e) {throw new IllegalArgumentException("Bulk purchase basis must be exact within 6 decimals",e);}
    }
}
