package com.binhlaig.pos.timecard.schedule;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.LocalTime;

@Entity
@Table(
        name = "timecard_schedules",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_timecard_schedules_shop_staff_date",
                columnNames = {"shop_id", "staff_id", "schedule_date"}
        )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TimecardSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "shop_code", nullable = false, length = 50)
    private String shopCode;

    @Column(name = "staff_id", nullable = false, length = 50)
    private String staffId;

    @Column(name = "staff_name", nullable = false, length = 180)
    private String staffName;

    @Column(name = "schedule_date", nullable = false)
    private LocalDate date;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(length = 100)
    private String role;

    @Column(columnDefinition = "text")
    private String note;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TimecardScheduleStatus status = TimecardScheduleStatus.DRAFT;

    @Column(name = "created_at")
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
    void prePersist() {
        Instant eventNow = Instant.now();
        LocalDateTime now = LocalDateTime.ofInstant(eventNow, java.time.ZoneOffset.UTC);
        if (createdAt == null) {
            createdAt = now;
            createdAtUtc = eventNow;
        }
        updatedAt = now;
        updatedAtUtc = eventNow;
    }

    @PreUpdate
    void preUpdate() {
        updatedAtUtc = Instant.now();
        updatedAt = LocalDateTime.ofInstant(updatedAtUtc, java.time.ZoneOffset.UTC);
    }
}
