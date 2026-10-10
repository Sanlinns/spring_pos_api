package com.binhlaig.pos.auth.session;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
class DeviceLocationTest {
    @Test void rejectsNonFiniteIncompleteAndOutOfRangeCoordinates() {
        for (var value : new DeviceLocation[] { new DeviceLocation(Double.NaN,1.0,0.0),
                new DeviceLocation(1.0,Double.POSITIVE_INFINITY,0.0), new DeviceLocation(1.0,2.0,Double.NaN),
                new DeviceLocation(null,1.0,null), new DeviceLocation(91.0,1.0,null),
                new DeviceLocation(1.0,-181.0,null), new DeviceLocation(1.0,1.0,-1.0) }) {
            assertThat(value.valid()).isFalse();
            assertThat(DeviceLocation.from(value.latitude(),value.longitude(),value.accuracy())).isEqualTo(DeviceLocation.NONE);
        }
        assertThat(DeviceLocation.from(-90.0,180.0,0.0).valid()).isTrue();
        assertThat(DeviceLocation.from(0.0,0.0,null).valid()).isTrue();
    }
}
