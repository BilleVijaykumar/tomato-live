package com.tomato.live.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeoUtilsTest {

    @Test
    void computesReasonableCityDistance() {
        // MG Road to Koramangala Bengaluru (~4.5 km)
        double dist = GeoUtils.distanceKm(12.9756, 77.6066, 12.9352, 77.6245);
        assertThat(dist).isBetween(4.0, 6.0);
    }

    @Test
    void rejectsOutOfBoundsCoordinates() {
        assertThatThrownBy(() -> GeoUtils.validateCoordinates(95.0, 77.0))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> GeoUtils.validateCoordinates(12.0, -190.0))
                .isInstanceOf(ApiException.class);
    }
}
