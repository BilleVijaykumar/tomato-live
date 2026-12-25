package com.tomato.live.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record OrderItemRequest(
            @NotBlank @Size(max = 160) String name,
            @Min(1) int quantity,
            @NotNull @Positive
            @JsonAlias({"unit_price", "price"})
            BigDecimal unitPrice
    ) {
    }

    public record CreateOrderRequest(
            @NotNull
            @JsonAlias("restaurant_id")
            UUID restaurantId,

            @Valid
            List<OrderItemRequest> items,

            @Positive
            BigDecimal total,

            @DecimalMin("-90.0") @DecimalMax("90.0")
            @JsonAlias("delivery_lat")
            Double deliveryLat,

            @DecimalMin("-180.0") @DecimalMax("180.0")
            @JsonAlias("delivery_lng")
            Double deliveryLng,

            @Size(max = 255)
            @JsonAlias("delivery_address")
            String deliveryAddress
    ) {
    }

    public record UpdateOrderStatusRequest(
            @NotNull OrderStatus status,
            @Size(max = 255) String reason
    ) {
    }

    public record OrderItemResponse(
            String name,
            int quantity,
            BigDecimal unitPrice
    ) {
    }

    public record OrderHistoryResponse(
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String changedByRole,
            String reason,
            Instant changedAt
    ) {
        public static OrderHistoryResponse from(OrderStatusHistory h) {
            return new OrderHistoryResponse(
                    h.getFromStatus(),
                    h.getToStatus(),
                    h.getChangedByRole(),
                    h.getReason(),
                    h.getChangedAt()
            );
        }
    }

    public record OrderResponse(
            UUID id,
            OrderStatus status,
            BigDecimal total,
            @JsonProperty("payment_status") PaymentStatus paymentStatus,
            @JsonProperty("customer_id") UUID customerId,
            @JsonProperty("restaurant_id") UUID restaurantId,
            @JsonProperty("assigned_rider_id") UUID assignedRiderId,
            @JsonProperty("delivery_lat") double deliveryLat,
            @JsonProperty("delivery_lng") double deliveryLng,
            @JsonProperty("delivery_address") String deliveryAddress,
            List<OrderItemResponse> items,
            @JsonProperty("estimated_eta_minutes") Integer estimatedEtaMinutes,
            @JsonProperty("dispatch_failure_reason") String dispatchFailureReason,
            @JsonProperty("dispatch_attempts") int dispatchAttempts,
            @JsonProperty("cancellation_reason") String cancellationReason,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("accepted_at") Instant acceptedAt,
            @JsonProperty("ready_at") Instant readyAt,
            @JsonProperty("assigned_at") Instant assignedAt,
            @JsonProperty("picked_up_at") Instant pickedUpAt,
            @JsonProperty("delivered_at") Instant deliveredAt,
            @JsonProperty("cancelled_at") Instant cancelledAt
    ) {
        public static OrderResponse from(Order o) {
            List<OrderItemResponse> itemResponses = o.getItems().stream()
                    .map(i -> new OrderItemResponse(i.getName(), i.getQuantity(), i.getUnitPrice()))
                    .toList();
            return new OrderResponse(
                    o.getId(),
                    o.getStatus(),
                    o.getTotal(),
                    o.getPaymentStatus(),
                    o.getCustomerId(),
                    o.getRestaurantId(),
                    o.getAssignedRiderId(),
                    o.getDeliveryLat(),
                    o.getDeliveryLng(),
                    o.getDeliveryAddress(),
                    itemResponses,
                    o.getEstimatedEtaMinutes(),
                    o.getDispatchFailureReason(),
                    o.getDispatchAttempts(),
                    o.getCancellationReason(),
                    o.getCreatedAt(),
                    o.getAcceptedAt(),
                    o.getReadyAt(),
                    o.getAssignedAt(),
                    o.getPickedUpAt(),
                    o.getDeliveredAt(),
                    o.getCancelledAt()
            );
        }
    }

    public record CreateOrderResult(OrderResponse order, boolean replayed) {
    }
}
