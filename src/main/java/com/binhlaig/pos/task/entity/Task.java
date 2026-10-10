// src/main/java/com/binhlaig/pos/task/entity/Task.java
package com.binhlaig.pos.task.entity;

import com.binhlaig.pos.staff.entity.Staff;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.Instant;

@Entity
@Table(name = "tasks")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Task {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    // frontend က "03:00 PM" လို string ပို့နေတာမို့ string အနေနဲ့ထား
    @Column(name = "due_date", length = 50)
    private String dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TaskStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TaskPriority priority;

    @Column(length = 100)
    private String subject;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_to")
    private Staff assignedTo;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "created_at", nullable = false, updatable = false)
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
        if (this.status == null) {
            this.status = TaskStatus.Pending;
        }
        if (this.priority == null) {
            this.priority = TaskPriority.Medium;
        }
    }

    @PreUpdate
    public void preUpdate() {
        updatedAtUtc = Instant.now();
        updatedAt = LocalDateTime.ofInstant(updatedAtUtc, java.time.ZoneOffset.UTC);
    }
}