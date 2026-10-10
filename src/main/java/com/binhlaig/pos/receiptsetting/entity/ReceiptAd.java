package com.binhlaig.pos.receiptsetting.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.Instant;

@Entity
@Table(name = "receipt_ads")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReceiptAd {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 255)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(nullable = false)
    private Boolean active;

    @Column(name = "sort_order")
    private Integer sortOrder;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "receipt_setting_id", nullable = false)
    private ReceiptSetting receiptSetting;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "created_at_utc", columnDefinition = "timestamptz")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Instant createdAtUtc;

    @com.fasterxml.jackson.annotation.JsonGetter("createdAt")
    public String createdAtValue() {
        return createdAtUtc != null ? createdAtUtc.toString() : (createdAt == null ? null : createdAt.toString());
    }

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "updated_at_utc", columnDefinition = "timestamptz")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Instant updatedAtUtc;

    @com.fasterxml.jackson.annotation.JsonGetter("updatedAt")
    public String updatedAtValue() {
        return updatedAtUtc != null ? updatedAtUtc.toString() : (updatedAt == null ? null : updatedAt.toString());
    }

    @PrePersist
    public void prePersist() {
        Instant eventNow = Instant.now();
        LocalDateTime now = LocalDateTime.ofInstant(eventNow, java.time.ZoneOffset.UTC);
        this.createdAt = now;
            createdAtUtc = eventNow;
        this.updatedAt = now;
        updatedAtUtc = eventNow;

        if (this.active == null) {
            this.active = true;
        }

        if (this.sortOrder == null) {
            this.sortOrder = 0;
        }
    }

    @PreUpdate
    public void preUpdate() {
        updatedAtUtc = Instant.now();
        updatedAt = LocalDateTime.ofInstant(updatedAtUtc, java.time.ZoneOffset.UTC);
    }
}