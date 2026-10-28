package com.binhlaig.pos.factory.costing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

public final class CostingDtos {
    private CostingDtos() {}
    public record Save(String title, Long version, List<CostingInput> items) {}
    public record Version(Long version) {}
    public record Item(Long id, String clientItemId, int displayOrder, CostingInput inputs,
            boolean originalImage, boolean packagedImage, PhotoStorage.Metadata originalMetadata,
            PhotoStorage.Metadata packagedMetadata, CostingCalculator.Result calculation,
            boolean archived, Instant archivedAt, Long archivedByAccountId) {}
    public record Totals(int includedItems, int totalItems, BigDecimal packedCost, BigDecimal revenue,
            BigDecimal profit, BigDecimal combinedMargin, BigDecimal discountedRevenue,
            BigDecimal discountedProfit, BigDecimal discountedCombinedMargin) {}
    public record Sheet(Long id, String title, String currencyCode, CostingSheet.Status status,
            int calculationVersion, Long version, Instant createdAt, Instant updatedAt, Instant finalizedAt,
            List<Item> items, Totals totals, boolean archived, Instant archivedAt, Long archivedByAccountId) {}
    public enum Slot { ORIGINAL, PACKAGED }
    public record Image(byte[] bytes, PhotoStorage.Metadata metadata) {}
}
