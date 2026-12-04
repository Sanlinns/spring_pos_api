package com.binhlaig.pos.receipt.dto;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import java.io.IOException;
import java.math.BigDecimal;

/** Keeps integer retry fingerprints unchanged and equivalent decimal spellings identical. */
public class ReceiptQuantitySerializer extends JsonSerializer<BigDecimal> {
    @Override public void serialize(BigDecimal value, JsonGenerator generator, SerializerProvider provider) throws IOException {
        generator.writeNumber(value.stripTrailingZeros().toPlainString());
    }
}
