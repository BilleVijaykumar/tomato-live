package com.tomato.live.order;

import java.time.Instant;
import java.util.UUID;

public final class OrderEvents {

    private OrderEvents() {
    }

    public record OrderReadyEvent(UUID orderId, UUID restaurantId, double lat, double lng) {
    }

    public record OrderStatusChangedEvent(
            UUID orderId,
            OrderStatus fromStatus,
            OrderStatus toStatus,
            UUID assignedRiderId,
            Instant changedAt,
            String reason
    ) {
    }

    public record OrderCancelledEvent(UUID orderId, UUID previousRiderId) {
    }
}
