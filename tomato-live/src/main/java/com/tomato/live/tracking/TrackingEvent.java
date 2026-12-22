package com.tomato.live.tracking;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.live.order.OrderStatus;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrackingEvent(
        @JsonProperty("event_type") String eventType,
        @JsonProperty("order_id") UUID orderId,
        OrderStatus status,
        @JsonProperty("rider_id") UUID riderId,
        Double lat,
        Double lng,
        @JsonProperty("distance_km") Double distanceKm,
        @JsonProperty("eta_minutes") Integer etaMinutes,
        String message,
        Instant timestamp
) {
}
