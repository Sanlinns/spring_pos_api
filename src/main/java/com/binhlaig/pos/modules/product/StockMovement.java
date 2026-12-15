package com.binhlaig.pos.modules.product;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "stock_movements", uniqueConstraints = @UniqueConstraint(columnNames = {"product_id", "reference"}))
@Getter @Setter @NoArgsConstructor
public class StockMovement {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long shopId;
    private Long purchaseId;
    private Long purchaseReturnId;
    @Column(precision = 24, scale = 8) private BigDecimal unitCost;
    private Long createdBy;
    private java.util.UUID requestId;
    @Column(nullable = false) private Long productId;
    @Column(nullable = false, length = 32) private String operation;
    @Column(nullable = false, precision = 20, scale = 3) private BigDecimal quantityDelta;
    @Column(nullable = false, precision = 20, scale = 3) private BigDecimal balanceBefore;
    @Column(nullable = false, precision = 20, scale = 3) private BigDecimal balanceAfter;
    @Column(nullable = false, length = 160) private String reference;
    @Column(length = 500) private String reason;
    @Column(nullable = false) private Instant createdAt = Instant.now();
}
