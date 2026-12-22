package com.tomato.live.dispatch;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OfferDtos {

    private OfferDtos() {
    }

    public record OfferItem(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId,
            OfferStatus status,
            @JsonProperty("distance_km") double distanceKm,
            boolean batched,
            @JsonProperty("expires_at") Instant expiresAt
    ) {
        public static OfferItem from(DeliveryOffer o) {
            return new OfferItem(
                    o.getId(),
                    o.getOrderId(),
                    o.getStatus(),
                    o.getDistanceKm(),
                    o.isBatched(),
                    o.getExpiresAt()
            );
        }
    }

    public record RiderOffersResponse(
            List<OfferItem> offers
    ) {
    }

    public record AcceptOfferResponse(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId,
            @JsonProperty("rider_id") UUID riderId,
            OfferStatus status,
            @JsonProperty("order_status") String orderStatus,
            @JsonProperty("rider_active_orders") int riderActiveOrders,
            @JsonProperty("rider_capacity") int riderCapacity,
            boolean batched,
            @JsonProperty("assigned_at") Instant assignedAt
    ) {
    }

    public record DispatchMessage(
            UUID orderId,
            Instant requestedAt,
            String reason
    ) {
    }

    public record OrderAssignedEvent(
            UUID orderId,
            UUID riderId,
            Double riderLat,
            Double riderLng,
            Instant assignedAt
    ) {
    }
}
