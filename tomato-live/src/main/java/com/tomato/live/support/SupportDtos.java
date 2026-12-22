package com.tomato.live.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SupportDtos {

    private SupportDtos() {
    }

    public record SupportAskRequest(
            @JsonProperty("order_id")
            @JsonAlias("orderId")
            UUID orderId,

            @NotBlank @Size(max = 1000)
            @JsonAlias({"message", "query"})
            String question
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SupportAskResponse(
            String answer,
            boolean grounded,
            @JsonProperty("order_found") boolean orderFound,
            @JsonProperty("order_id") UUID orderId,
            String status,
            @JsonProperty("payment_status") String paymentStatus,
            @JsonProperty("eta_minutes") Integer etaMinutes,
            @JsonProperty("delay_reason") DelayReason delayReason,
            @JsonProperty("rider_id") UUID riderId,
            @JsonProperty("rider_online") Boolean riderOnline,
            @JsonProperty("tools_used") List<String> toolsUsed,
            String source,
            Map<String, Object> facts
    ) {
    }
}
