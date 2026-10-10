//package com.binhlaig.pos.timecard.entity;
//
//import jakarta.persistence.*;
//import lombok.*;
//
//import java.time.LocalDateTime;
//import java.time.Instant;
//
//@Entity
//@Table(name = "timecard_breaks")
//@Getter
//@Setter
//@NoArgsConstructor
//@AllArgsConstructor
//@Builder
//public class TimecardBreak {
//
//    @Id
//    @GeneratedValue(strategy = GenerationType.IDENTITY)
//    private Long id;
//
//    @ManyToOne(fetch = FetchType.LAZY)
//    @JoinColumn(name = "shift_id", nullable = false)
//    private TimecardShift shift;
//
//    @Column(name = "start_time", nullable = false)
//    private LocalDateTime startTime;
//
//    @Column(name = "end_time")
//    private LocalDateTime endTime;
//}






package com.binhlaig.pos.timecard.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.Instant;

@Entity
@Table(name = "timecard_breaks")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TimecardBreak {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shift_id", nullable = false)
    private TimecardShift shift;

    @Column(name = "start_time", nullable = false)
    private LocalDateTime startTime;

    @Column(name = "start_time_utc", columnDefinition = "timestamptz")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Instant startTimeUtc;

    @com.fasterxml.jackson.annotation.JsonGetter("startTime")
    public String startTimeValue() {
        return startTimeUtc != null ? startTimeUtc.toString() : (startTime == null ? null : startTime.toString());
    }

    @Column(name = "end_time")
    private LocalDateTime endTime;

    @Column(name = "end_time_utc", columnDefinition = "timestamptz")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Instant endTimeUtc;

    @com.fasterxml.jackson.annotation.JsonGetter("endTime")
    public String endTimeValue() {
        return endTimeUtc != null ? endTimeUtc.toString() : (endTime == null ? null : endTime.toString());
    }
    @PrePersist
    @PreUpdate
    void syncUtcMirrors() {
        if (startTimeUtc != null) startTime = LocalDateTime.ofInstant(startTimeUtc, java.time.ZoneOffset.UTC);
        if (endTimeUtc != null) endTime = LocalDateTime.ofInstant(endTimeUtc, java.time.ZoneOffset.UTC);
    }
}
