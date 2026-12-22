package com.tomato.live.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    public record PaymentWebhookData(
            @NotNull @JsonProperty("order_id") UUID orderId,
            @NotNull @Positive BigDecimal amount
    ) {
    }

    public record PaymentWebhookPayload(
            @NotBlank String id,
            @NotBlank String type,
            @NotNull @Valid PaymentWebhookData data
    ) {
    }

    public record PaymentWebhookResponse(
            String status,
            @JsonProperty("event_id") String eventId,
            @JsonProperty("order_id") UUID orderId,
            @JsonProperty("payment_status") String paymentStatus
    ) {
    }
}
