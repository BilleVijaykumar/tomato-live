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

        double speedKmh = Math.max(5.0, properties.getEta().getAverageSpeedKmh());
        int surgePenalty = computeSurgePenaltyMinutes();
        int pickupBuffer = properties.getEta().getPickupBufferMinutes();

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        double restLat = restaurant != null ? restaurant.getLat() : order.getDeliveryLat();
        double restLng = restaurant != null ? restaurant.getLng() : order.getDeliveryLng();
        int prepMinutes = restaurant != null ? restaurant.getAvgPrepMinutes() : 12;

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

        double restToDropKm = GeoUtils.distanceKm(restLat, restLng, order.getDeliveryLat(), order.getDeliveryLng());

        if (order.getStatus() == OrderStatus.PICKED_UP) {
            double remainingKm = riderLat != null
                    ? GeoUtils.distanceKm(riderLat, riderLng, order.getDeliveryLat(), order.getDeliveryLng())
                    : restToDropKm;
            int eta = Math.max(1, (int) Math.ceil((remainingKm / speedKmh) * 60.0));
            return new EtaEstimate(eta, GeoUtils.round(remainingKm, 2), riderLat, riderLng);
        }

        double riderToRestKm = riderLat != null
                ? GeoUtils.distanceKm(riderLat, riderLng, restLat, restLng)
                : 1.5; // default nominal rider approach distance until assigned

        double travelMinutes = ((riderToRestKm + restToDropKm) / speedKmh) * 60.0;
        double remainingPrep = switch (order.getStatus()) {
            case PLACED -> prepMinutes;
            case ACCEPTED -> Math.max(3, prepMinutes * 0.6);
            case READY -> 0;
            default -> 0;
        };

        int eta = Math.max(1, (int) Math.ceil(remainingPrep + travelMinutes + pickupBuffer + surgePenalty));
        double totalRemainingKm = riderLat != null ? riderToRestKm + restToDropKm : restToDropKm;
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
