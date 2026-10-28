package com.binhlaig.pos.factory.costing;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity @Table(name = "factory_costing_items") @Getter @Setter
public class CostingItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "costing_sheet_id", nullable = false) CostingSheet sheet;
    @Column(nullable = false, length = 100) String clientItemId;
    int displayOrder;
    boolean archived;
    java.time.Instant archivedAt;
    Long archivedByAccountId;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb", nullable = false) CostingInput inputs;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb") CostingCalculator.Result snapshot;
    String originalImageStorageKey, packagedImageStorageKey;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb") PhotoStorage.Metadata originalMetadata;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "jsonb") PhotoStorage.Metadata packagedMetadata;
}
