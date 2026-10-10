package com.binhlaig.pos.calendar;

import com.binhlaig.pos.auth.AccountPrincipal;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.*;

@Entity
@Table(name = "calendar_entries")
@Getter
@NoArgsConstructor
public class CalendarEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "shop_id", nullable = false, updatable = false)
    private Long shopId;
    @Enumerated(EnumType.STRING)
    @Column(name = "creator_account_type", nullable = false, length = 10, updatable = false)
    private AccountPrincipal.AccountType creatorAccountType;
    @Column(name = "creator_account_id", nullable = false, updatable = false)
    private Long creatorAccountId;
    @Column(nullable = false, length = 200)
    private String title;
    @Column(length = 10000)
    private String note;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private CalendarEntryKind kind;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    private CalendarEntryPriority priority;
    @Column(name = "entry_date", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LOCAL_DATE)
    private LocalDate date;
    @Column(name = "end_date", nullable = false)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LOCAL_DATE)
    private LocalDate endDate;
    @Column(name = "entry_time")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LOCAL_TIME)
    private LocalTime time;
    @Column(name = "end_time")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LOCAL_TIME)
    private LocalTime endTime;
    @Column(length = 200)
    private String assignee;
    @Column(nullable = false)
    private boolean completed;
    @Version @Column(nullable = false)
    private Long version;
    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "timestamptz")
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false, columnDefinition = "timestamptz")
    private Instant updatedAt;

    static CalendarEntry create(AccountPrincipal principal, CalendarEntryRequest request) {
        CalendarEntry entry = new CalendarEntry();
        entry.shopId = principal.shopId();
        entry.creatorAccountType = principal.accountType();
        entry.creatorAccountId = principal.accountId();
        entry.edit(request);
        return entry;
    }
    void edit(CalendarEntryRequest request) {
        title = request.title().strip();
        note = request.note();
        kind = request.kind();
        priority = request.priority();
        date = request.date();
        endDate = request.endDate();
        time = request.time();
        endTime = request.endTime();
        assignee = request.assignee() == null ? null : request.assignee().strip();
        completed = request.completed();
        // Force even an otherwise unchanged PUT to advance the concurrency version.
        updatedAt = auditNow();
    }
    private static Instant auditNow() { return Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS); }
    @PrePersist void inserted() { createdAt = auditNow(); updatedAt = createdAt; }
    @PreUpdate void updated() { updatedAt = auditNow(); }
}
