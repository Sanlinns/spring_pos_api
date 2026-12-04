package com.binhlaig.pos.modules.sheet.entity;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="workbooks", schema="sheet") @Getter @Setter
public class Workbook {
 @Id @GeneratedValue(strategy=GenerationType.UUID) private UUID id;
 @Column(nullable=false, length=255) private String ownerId;
 @Column(nullable=false, length=255) private String name;
 @JdbcTypeCode(SqlTypes.JSON) @Column(nullable=false,columnDefinition="jsonb") private JsonNode data;
 @Column(nullable=false) private boolean starred;
 @Version @Column(nullable=false) private Long revision;
 @Column(nullable=false) private Instant createdAt;
 @Column(nullable=false) private Instant updatedAt;
 private Instant lastOpenedAt;
 private Instant deletedAt;
 @PrePersist void created() { createdAt=updatedAt=Instant.now(); }
 @PreUpdate void updated() { updatedAt=Instant.now(); }
}
