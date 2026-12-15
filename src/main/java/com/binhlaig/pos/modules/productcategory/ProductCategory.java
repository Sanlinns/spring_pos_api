package com.binhlaig.pos.modules.productcategory;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity @Table(name="product_categories") @Getter @Setter @NoArgsConstructor
public class ProductCategory {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(nullable=false) private Long shopId;
    @Column(nullable=false,length=64) private String code;
    @Column(nullable=false,length=120) private String name;
    @Column(length=1000) private String description;
    @Column(nullable=false) private boolean active=true;
    @Column(nullable=false,updatable=false) private Instant createdAt;
    @Column(nullable=false) private Instant updatedAt;
    private Long createdByUserId;
    @PrePersist void create() { createdAt=updatedAt=Instant.now(); }
    @PreUpdate void update() { updatedAt=Instant.now(); }
}
