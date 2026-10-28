package com.binhlaig.pos.factory.costing;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.*;

@Entity @Table(name = "factory_costing_sheets") @Getter @Setter
public class CostingSheet {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @Column(nullable = false, updatable = false) Long shopId;
    @Column(nullable = false, updatable = false) Long createdByAccountId;
    @Column(nullable = false, length = 200) String title;
    @Column(nullable = false, length = 3, updatable = false) String currencyCode;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 30) Status status = Status.DRAFT;
    int calculationVersion = CostingCalculator.VERSION;
    @Version Long version;
    Instant createdAt = Instant.now(), updatedAt = Instant.now(), finalizedAt;
    boolean archived;
    Instant archivedAt;
    Long archivedByAccountId;
    @OneToMany(mappedBy = "sheet", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder asc") List<CostingItem> items = new ArrayList<>();
    public enum Status { DRAFT, FINALIZED }
}
