package com.tomato.live.support;

import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.DeliveryOffer;
import com.tomato.live.dispatch.DeliveryOfferRepository;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.LocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.rider.Rider;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.tracking.EtaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Deterministic read-only tool layer queried by the AI Support agent.
 * Ensures every support answer is grounded strictly in persisted order, dispatch, and location state.
 */
@Service
@RequiredArgsConstructor
public class SupportToolService {

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final DeliveryOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final EtaService etaService;
    private final AppProperties properties;

    @Transactional(readOnly = true)
    public Optional<Order> getOrder(UUID orderId) {
        return orderRepository.findById(orderId);
    }

    @Transactional(readOnly = true)
    public RiderSnapshot getRiderSnapshot(UUID riderId) {
        if (riderId == null) {
            return null;
        }
        Rider rider = riderRepository.findById(riderId).orElse(null);
        if (rider == null) {
            return null;
        }
        Instant now = Instant.now();
        Optional<LocationDtos.RiderCoordinate> liveCoord = locationStore.getRiderLocation(riderId, now);
        boolean online = liveCoord.isPresent() || rider.isOnlineAndFresh(now, properties.getLocation().getOfflineThresholdSeconds());
        Double lat = liveCoord.map(LocationDtos.RiderCoordinate::lat).orElse(rider.getLastLat());
        Double lng = liveCoord.map(LocationDtos.RiderCoordinate::lng).orElse(rider.getLastLng());
        Instant lastSeen = liveCoord.map(LocationDtos.RiderCoordinate::lastSeenAt).orElse(rider.getLastSeenAt());
        return new RiderSnapshot(rider.getId(), rider.getName(), online, lat, lng, lastSeen);
    }

    @Transactional(readOnly = true)
    public DispatchSnapshot getDispatchSnapshot(UUID orderId) {
        List<DeliveryOffer> pending = offerRepository.findPendingOffersForOrder(orderId);
        int excludedCount = offerRepository.findExcludedRiderIdsForOrder(orderId).size();
        boolean hasActivePending = pending.stream()
                .anyMatch(o -> o.getStatus() == OfferStatus.PENDING && o.getExpiresAt().isAfter(Instant.now()));
        return new DispatchSnapshot(hasActivePending, excludedCount);
    }

    @Transactional(readOnly = true)
    public EtaService.EtaEstimate getEtaSnapshot(Order order, RiderSnapshot rider) {
        return etaService.estimateEta(
                order,
                rider != null && rider.online() ? rider.lat() : null,
                rider != null && rider.online() ? rider.lng() : null
        );
    }

    public DelayReason classifyDelayReason(Order order, RiderSnapshot rider, DispatchSnapshot dispatch, Instant now) {
        if (order.getStatus() == OrderStatus.DELIVERED) {
            return DelayReason.NONE;
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return DelayReason.CANCELLED;
        }
        if (order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            return DelayReason.PAYMENT_PENDING;
        }

        long orderAgeMinutes = order.getCreatedAt() != null
                ? Duration.between(order.getCreatedAt(), now).toMinutes()
                : 0;
        long readyWaitMinutes = order.getReadyAt() != null
                ? Duration.between(order.getReadyAt(), now).toMinutes()
                : 0;

        if (order.getStatus() == OrderStatus.READY && order.getAssignedRiderId() == null) {
            if (dispatch.attemptedRidersCount() >= 2 && !dispatch.hasActivePendingOffer()) {
                return DelayReason.OFFER_TIMEOUT_CHURN;
            }
            if (readyWaitMinutes >= 1 || !dispatch.hasActivePendingOffer()) {
                return DelayReason.NO_RIDER_AVAILABLE;
            }
            return DelayReason.NONE;
        }

        if (order.getAssignedRiderId() != null && rider != null && !rider.online()) {
            return DelayReason.RIDER_OFFLINE;
        }

        if (order.getStatus() == OrderStatus.PLACED || order.getStatus() == OrderStatus.ACCEPTED) {
            if (orderAgeMinutes >= Math.max(15, properties.getSupport().getLateThresholdMinutes() / 2)) {
                return DelayReason.RESTAURANT_PREP_DELAY;
            }
            return DelayReason.NONE;
        }

        if (order.getStatus() == OrderStatus.READY && order.getAssignedRiderId() != null) {
            if (readyWaitMinutes >= 8) {
                return DelayReason.AWAITING_PICKUP;
            }
            return DelayReason.NONE;
        }

        if (order.getStatus() == OrderStatus.PICKED_UP) {
            if (orderAgeMinutes >= properties.getSupport().getLateThresholdMinutes()) {
                return DelayReason.TRAFFIC_OR_DISTANCE;
            }
            return DelayReason.NONE;
        }

        return DelayReason.UNKNOWN;
    }

    public record RiderSnapshot(UUID id, String name, boolean online, Double lat, Double lng, Instant lastSeenAt) {
    }

    public record DispatchSnapshot(boolean hasActivePendingOffer, int attemptedRidersCount) {
    }
}
