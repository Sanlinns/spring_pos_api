package com.binhlaig.pos.modules.productmaster;
import com.binhlaig.pos.modules.product.ProductType;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity @Table(name="product_masters") @Getter @Setter @NoArgsConstructor
public class ProductMaster {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(nullable=false) private Long shopId;
    @Column(nullable=false) private Long categoryId;
    @Column(nullable=false,length=255) private String productName;
    @Column(nullable=false,length=30) private String unit;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=32) private ProductType productType=ProductType.OTHER;
    @Column(length=512) private String imagePath;
    @Column(columnDefinition="text") private String note;
    @Column(nullable=false) private boolean active=true;
    @Version private Long version;
    @Column(nullable=false,updatable=false) private Instant createdAt;
    @Column(nullable=false) private Instant updatedAt;
    @PrePersist void create() { createdAt=updatedAt=Instant.now(); }
    @PreUpdate void update() { updatedAt=Instant.now(); }
}
