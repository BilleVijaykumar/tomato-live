package com.tomato.live.dispatch;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.live.order.Order;
import com.tomato.live.restaurant.Restaurant;

import java.math.BigDecimal;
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
            @JsonProperty("expires_at") Instant expiresAt,
            @JsonProperty("restaurant_name") String restaurantName,
            @JsonProperty("pickup_address") String pickupAddress,
            @JsonProperty("pickup_lat") Double pickupLat,
            @JsonProperty("pickup_lng") Double pickupLng,
            @JsonProperty("delivery_address") String deliveryAddress,
            @JsonProperty("delivery_lat") Double deliveryLat,
            @JsonProperty("delivery_lng") Double deliveryLng,
            @JsonProperty("delivery_distance_km") Double deliveryDistanceKm,
            @JsonProperty("estimated_eta_minutes") Integer estimatedEtaMinutes,
            @JsonProperty("order_total") BigDecimal orderTotal
    ) {
        public static OfferItem from(DeliveryOffer o) {
            return from(o, null, null, null);
        }

        public static OfferItem from(DeliveryOffer o, Order order, Restaurant restaurant, Double deliveryDistanceKm) {
            return new OfferItem(
                    o.getId(),
                    o.getOrderId(),
                    o.getStatus(),
                    o.getDistanceKm(),
                    o.isBatched(),
                    o.getExpiresAt(),
                    restaurant != null ? restaurant.getName() : null,
                    restaurant != null ? restaurant.getAddress() : null,
                    restaurant != null ? restaurant.getLat() : null,
                    restaurant != null ? restaurant.getLng() : null,
                    order != null ? order.getDeliveryAddress() : null,
                    order != null ? order.getDeliveryLat() : null,
                    order != null ? order.getDeliveryLng() : null,
                    deliveryDistanceKm,
                    order != null ? order.getEstimatedEtaMinutes() : null,
                    order != null ? order.getTotal() : null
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
