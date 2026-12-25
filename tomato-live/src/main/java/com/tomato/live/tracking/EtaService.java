package com.tomato.live.tracking;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.LocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

/**
 * Isolated approximate ETA calculation service.
 * Uses straight-line Haversine distance multiplied by a configurable road-distance multiplier
 * and divided by average city speed (no external paid routing API required).
 */
@Service
@RequiredArgsConstructor
public class EtaService {

    private final AppProperties properties;
    private final RestaurantRepository restaurantRepository;
    private final OrderRepository orderRepository;
    private final LocationStore locationStore;

    public EtaEstimate estimateEta(Order order, Double overrideRiderLat, Double overrideRiderLng) {
        if (order.getStatus() == OrderStatus.DELIVERED) {
            return new EtaEstimate(0, 0.0, null, null);
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return new EtaEstimate(null, null, null, null);
        }
        if (!GeoUtils.isValidCoordinates(order.getDeliveryLat(), order.getDeliveryLng())) {
            return new EtaEstimate(null, null, null, null);
        }

        double speedKmh = Math.max(5.0, properties.getEta().getAverageSpeedKmh());
        double roadMultiplier = Math.max(1.0, properties.getEta().getRoadDistanceMultiplier());
        int surgePenalty = computeSurgePenaltyMinutes();
        int pickupBuffer = Math.max(0, properties.getEta().getPickupBufferMinutes());

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        boolean hasValidRestaurantCoords = restaurant != null
                && GeoUtils.isValidCoordinates(restaurant.getLat(), restaurant.getLng());
        double restLat = hasValidRestaurantCoords ? restaurant.getLat() : order.getDeliveryLat();
        double restLng = hasValidRestaurantCoords ? restaurant.getLng() : order.getDeliveryLng();
        int prepMinutes = restaurant != null ? Math.max(0, restaurant.getAvgPrepMinutes()) : 12;

        Double riderLat = overrideRiderLat;
        Double riderLng = overrideRiderLng;
        if ((riderLat == null || riderLng == null) && order.getAssignedRiderId() != null) {
            Optional<LocationDtos.RiderCoordinate> coord =
                    locationStore.getRiderLocation(order.getAssignedRiderId(), Instant.now());
            if (coord.isPresent()) {
                riderLat = coord.get().lat();
                riderLng = coord.get().lng();
            }
        }
        if (riderLat != null && !GeoUtils.isValidCoordinates(riderLat, riderLng)) {
            riderLat = null;
            riderLng = null;
        }

        double restToDropRoadKm = GeoUtils.distanceKm(restLat, restLng, order.getDeliveryLat(), order.getDeliveryLng())
                * roadMultiplier;

        if (order.getStatus() == OrderStatus.PICKED_UP) {
            double remainingRoadKm = riderLat != null
                    ? GeoUtils.distanceKm(riderLat, riderLng, order.getDeliveryLat(), order.getDeliveryLng()) * roadMultiplier
                    : restToDropRoadKm;
            int eta = Math.max(1, (int) Math.ceil((remainingRoadKm / speedKmh) * 60.0));
            return new EtaEstimate(eta, GeoUtils.round(remainingRoadKm, 2), riderLat, riderLng);
        }

        double riderToRestRoadKm = riderLat != null
                ? GeoUtils.distanceKm(riderLat, riderLng, restLat, restLng) * roadMultiplier
                : 1.5 * roadMultiplier; // nominal approach distance until assigned

        double travelMinutes = ((riderToRestRoadKm + restToDropRoadKm) / speedKmh) * 60.0;
        double remainingPrep = switch (order.getStatus()) {
            case PLACED -> prepMinutes;
            case ACCEPTED -> Math.max(3, prepMinutes * 0.6);
            case READY -> 0;
            default -> 0;
        };

        int eta = Math.max(1, (int) Math.ceil(remainingPrep + travelMinutes + pickupBuffer + surgePenalty));
        double totalRemainingKm = riderLat != null ? riderToRestRoadKm + restToDropRoadKm : restToDropRoadKm;
        return new EtaEstimate(eta, GeoUtils.round(totalRemainingKm, 2), riderLat, riderLng);
    }

    private int computeSurgePenaltyMinutes() {
        try {
            long pendingDemand = orderRepository.countPendingDemand();
            long onlineRiders = Math.max(1L, locationStore.countOnlineRiders(Instant.now()));
            if (pendingDemand <= onlineRiders) {
                return 0;
            }
            int excess = (int) (pendingDemand - onlineRiders);
            return Math.min(properties.getEta().getMaxSurgePenaltyMinutes(),
                    excess * properties.getEta().getSurgePenaltyPerOrderMinutes());
        } catch (Exception ex) {
            return 0;
        }
    }

    public record EtaEstimate(Integer etaMinutes, Double distanceKm, Double riderLat, Double riderLng) {
    }
}
