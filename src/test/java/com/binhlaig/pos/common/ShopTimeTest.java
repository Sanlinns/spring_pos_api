package com.binhlaig.pos.common;

import com.binhlaig.pos.admin.Shop;
import com.binhlaig.pos.admin.ShopRepository;
import com.binhlaig.pos.receipt.entity.PosReceipt;
import com.binhlaig.pos.restaurant.payment.RestaurantOrder;
import com.binhlaig.pos.restaurant.order.RestaurantOpenOrderResponse;
import com.binhlaig.pos.timecard.entity.TimecardShift;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShopTimeTest {
    @Test void sameInstantHasDifferentShopWorkingDates() {
        ShopRepository shops = mock(ShopRepository.class);
        when(shops.findById(1L)).thenReturn(Optional.of(Shop.builder().id(1L).timezone("Asia/Tokyo").build()));
        when(shops.findById(2L)).thenReturn(Optional.of(Shop.builder().id(2L).timezone("Asia/Yangon").build()));
        ShopTime time = new ShopTime(shops);
        Instant event = Instant.parse("2026-10-05T16:30:00Z");
        assertThat(time.workDate(1L, event)).isEqualTo(LocalDate.of(2026,10,6));
        assertThat(time.workDate(2L, event)).isEqualTo(LocalDate.of(2026,10,5));
        assertThat(event.atZone(time.zone(1L)).toLocalTime()).isEqualTo(LocalTime.of(1,30));
        assertThat(event.atZone(time.zone(2L)).toLocalTime()).isEqualTo(LocalTime.of(23,0));
        verify(shops, times(2)).findById(1L);
        verify(shops, times(2)).findById(2L);
    }

    @Test void acceptsOnlySupportedIanaZones() {
        assertThat(ShopTime.validate("Asia/Tokyo")).isEqualTo("Asia/Tokyo");
        assertThat(ShopTime.validate("Asia/Yangon")).isEqualTo("Asia/Yangon");
        for (String zone : new String[]{"Invalid/Timezone", "UTC", "Japan", "", null}) {
            assertThatThrownBy(() -> ShopTime.validate(zone)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void receiptAndTimecardPreferUtcWithoutReinterpretingLegacyHistory() throws Exception {
        Instant now = Instant.parse("2026-10-06T00:00:00Z");
        LocalDateTime legacy = LocalDateTime.of(2026,10,6,9,0);
        PosReceipt receipt = PosReceipt.builder().createdAt(legacy).build();
        assertThat(receipt.createdAtValue()).isEqualTo("2026-10-06T09:00");
        receipt.setCreatedAtUtc(now);
        assertThat(receipt.createdAtValue()).isEqualTo(now.toString());
        assertThat(receipt.getCreatedAt()).isEqualTo(legacy);
        TimecardShift shift = TimecardShift.builder().clockInTimeUtc(now).workDate(LocalDate.of(2026,10,6)).build();
        assertThat(shift.clockInTimeValue()).isEqualTo(now.toString());
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        assertThat(json.readTree(json.writeValueAsString(shift)).get("clockInTime").asText()).isEqualTo(now.toString());
        RestaurantOrder order = RestaurantOrder.builder().createdAt(now).build();
        assertThat(order.getCreatedAt()).isEqualTo(now);
    }
}
