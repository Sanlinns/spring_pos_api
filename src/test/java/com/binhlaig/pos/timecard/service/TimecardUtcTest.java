package com.binhlaig.pos.timecard.service;

import com.binhlaig.pos.admin.*;
import com.binhlaig.pos.auth.JwtService;
import com.binhlaig.pos.common.ShopTime;
import com.binhlaig.pos.staff.entity.Staff;
import com.binhlaig.pos.staff.repository.StaffRepository;
import com.binhlaig.pos.timecard.dto.ClockInRequest;
import com.binhlaig.pos.timecard.entity.*;
import com.binhlaig.pos.timecard.repository.*;
import com.binhlaig.pos.user.UserRepository;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TimecardUtcTest {
    @Test void allTimecardActionsUseUtcAndAuthenticatedShop() {
        for (String zone : List.of("Asia/Tokyo", "Asia/Yangon")) {
            var shifts = mock(TimecardShiftRepository.class);
            var breaks = mock(TimecardBreakRepository.class);
            var staff = mock(StaffRepository.class);
            var shops = mock(ShopRepository.class);
            var jwt = mock(JwtService.class);
            when(jwt.extractUsername("token")).thenReturn("owner");
            when(jwt.extractShopId("token")).thenReturn(10L);
            when(jwt.extractShopCode("token")).thenReturn("SHOP");
            when(shops.findById(10L)).thenReturn(Optional.of(Shop.builder().id(10L).timezone(zone).build()));
            when(staff.findByIdAndShopId(5L, 10L)).thenReturn(Optional.of(Staff.builder().id(5L).shopId(10L).build()));
            final TimecardShift[] saved = {null};
            when(shifts.save(any())).thenAnswer(call -> { saved[0] = call.getArgument(0); saved[0].setId(1L); return saved[0]; });
            var service = new TimecardService(shifts, breaks, staff, mock(UserRepository.class), jwt, new ShopTime(shops));
            var request = new ClockInRequest(); request.setEmployeeId(5L);
            Instant before = Instant.now();
            var response = service.clockIn(request, "Bearer token");
            Instant event = Instant.parse(response.getClockInTime());
            assertThat(event).isBetween(before, Instant.now());
            assertThat(response.getWorkDate()).isEqualTo(event.atZone(ZoneId.of(zone)).toLocalDate().toString());
            when(shifts.findByIdAndShopId(1L,10L)).thenReturn(Optional.of(saved[0]));
            service.startBreak(1L, "Bearer token");
            var br = saved[0].getBreaks().getFirst();
            assertThat(br.getStartTimeUtc()).isBetween(before, Instant.now());
            when(breaks.findFirstByShiftIdAndEndTimeIsNullOrderByStartTimeDesc(1L)).thenReturn(Optional.of(br));
            service.endBreak(1L, "Bearer token");
            assertThat(br.getEndTimeUtc()).isBetween(before, Instant.now());
            service.clockOut(1L, "Bearer token");
            assertThat(saved[0].getClockOutTimeUtc()).isBetween(before, Instant.now());
            verify(staff).findByIdAndShopId(5L,10L);
            verify(shifts, times(4)).findByIdAndShopId(1L,10L);
            when(shifts.findByIdAndShopId(99L,10L)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.clockOut(99L, "Bearer token")).hasMessage("Shift not found");
        }
    }
}
