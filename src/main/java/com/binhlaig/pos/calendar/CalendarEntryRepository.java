package com.binhlaig.pos.calendar;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;
import java.util.*;

public interface CalendarEntryRepository extends JpaRepository<CalendarEntry, Long> {
    Optional<CalendarEntry> findByIdAndShopId(Long id, Long shopId);
    @Query("""
        select e from CalendarEntry e
        where e.shopId = :shopId and e.date <= :to and e.endDate >= :from
        order by e.date, case when e.time is null then 0 else 1 end, e.time, e.id
        """)
    List<CalendarEntry> overlapping(@Param("shopId") Long shopId,
            @Param("from") LocalDate from, @Param("to") LocalDate to);
}
