package com.tomato.live.tracking;

import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.LocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class EtaServiceTest {

    private AppProperties properties;
    private RestaurantRepository restaurantRepository;
    private OrderRepository orderRepository;
    private LocationStore locationStore;
    private EtaService etaService;

    @BeforeEach
    void setUp() {
        properties = new AppProperties();
        properties.getEta().setAverageSpeedKmh(24.0);
        properties.getEta().setRoadDistanceMultiplier(1.3);
        properties.getEta().setPickupBufferMinutes(3);

        restaurantRepository = Mockito.mock(RestaurantRepository.class);
        orderRepository = Mockito.mock(OrderRepository.class);
        locationStore = Mockito.mock(LocationStore.class);
        etaService = new EtaService(properties, restaurantRepository, orderRepository, locationStore);

        when(orderRepository.countPendingDemand()).thenReturn(0L);
        when(locationStore.countOnlineRiders(any())).thenReturn(5L);
    }

    @Test
    void appliesRoadDistanceMultiplierWhenRecalculatingEta() {
        UUID restId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(
                Restaurant.builder().id(restId).lat(12.9716).lng(77.5946).avgPrepMinutes(12).open(true).build()));

        Order order = Order.builder()
                .id(UUID.randomUUID())
                .restaurantId(restId)
                .assignedRiderId(riderId)
                .status(OrderStatus.PICKED_UP)
                .deliveryLat(12.9716)
                .deliveryLng(77.6316) // ~4.01 km straight-line east
                .build();

        // Farther rider location -> larger ETA
        when(locationStore.getRiderLocation(any(), any())).thenReturn(Optional.of(
                new LocationDtos.RiderCoordinate(riderId, 12.9716, 77.5946, Instant.now())));
        EtaService.EtaEstimate far = etaService.estimateEta(order, null, null);

        // Closer rider location -> smaller ETA
        EtaService.EtaEstimate close = etaService.estimateEta(order, 12.9716, 77.6216);

        assertThat(far.distanceKm()).isGreaterThan(4.5); // 4.01 * 1.3 ≈ 5.21 km
        assertThat(close.etaMinutes()).isLessThan(far.etaMinutes());
    }

    @Test
    void handlesStationaryZeroDistanceDeliveredAndCancelled() {
        UUID restId = UUID.randomUUID();
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(
                Restaurant.builder().id(restId).lat(12.9716).lng(77.5946).avgPrepMinutes(10).open(true).build()));

        Order pickedUpAtDest = Order.builder()
                .id(UUID.randomUUID())
                .restaurantId(restId)
                .status(OrderStatus.PICKED_UP)
                .deliveryLat(12.9716)
                .deliveryLng(77.5946)
                .build();
        EtaService.EtaEstimate zeroDist = etaService.estimateEta(pickedUpAtDest, 12.9716, 77.5946);
        assertThat(zeroDist.etaMinutes()).isEqualTo(1);

        pickedUpAtDest.setStatus(OrderStatus.DELIVERED);
        assertThat(etaService.estimateEta(pickedUpAtDest, null, null).etaMinutes()).isEqualTo(0);

        pickedUpAtDest.setStatus(OrderStatus.CANCELLED);
        assertThat(etaService.estimateEta(pickedUpAtDest, null, null).etaMinutes()).isNull();
    }
}
