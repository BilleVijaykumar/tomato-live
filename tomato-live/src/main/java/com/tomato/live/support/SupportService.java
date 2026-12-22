package com.tomato.live.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderService;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.tracking.EtaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class SupportService {

    private final SupportToolService toolService;
    private final OrderService orderService;
    private final AppProperties properties;
    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper objectMapper;

    public SupportDtos.SupportAskResponse ask(SupportDtos.SupportAskRequest request, AuthenticatedUser user) {
        List<String> toolsUsed = new ArrayList<>();
        UUID orderId = request.orderId();

        if (orderId == null) {
            return new SupportDtos.SupportAskResponse(
                    "Please provide your order_id so I can check live order status, rider location, and ETA.",
                    true,
                    false,
                    null,
                    null,
                    null,
                    null,
                    DelayReason.ORDER_NOT_FOUND,
                    null,
                    null,
                    toolsUsed,
                    "GROUNDED_RULE_ENGINE",
                    Map.of("reason", "missing_order_id")
            );
        }

        toolsUsed.add("getOrder");
        Optional<Order> orderOpt = toolService.getOrder(orderId);
        if (orderOpt.isEmpty()) {
            return new SupportDtos.SupportAskResponse(
                    "I could not find an order with ID " + orderId + ". Please verify the order ID and try again.",
                    true,
                    false,
                    orderId,
                    null,
                    null,
                    null,
                    DelayReason.ORDER_NOT_FOUND,
                    null,
                    null,
                    toolsUsed,
                    "GROUNDED_RULE_ENGINE",
                    Map.of("order_id", orderId.toString(), "exists", false)
            );
        }

        Order order = orderOpt.get();
        orderService.authorizeOrderRead(order, user);

        toolsUsed.add("getDispatchSnapshot");
        SupportToolService.DispatchSnapshot dispatch = toolService.getDispatchSnapshot(order.getId());

        SupportToolService.RiderSnapshot rider = null;
        if (order.getAssignedRiderId() != null) {
            toolsUsed.add("getRiderLocation");
            rider = toolService.getRiderSnapshot(order.getAssignedRiderId());
        }

        toolsUsed.add("estimateEta");
        EtaService.EtaEstimate eta = toolService.getEtaSnapshot(order, rider);

        toolsUsed.add("classifyDelayReason");
        Instant now = Instant.now();
        DelayReason delayReason = toolService.classifyDelayReason(order, rider, dispatch, now);

        Map<String, Object> facts = buildFactsMap(order, rider, dispatch, eta, delayReason, now);
        String fallbackAnswer = buildGroundedAnswer(request.question(), order, rider, dispatch, eta, delayReason, now);

        String finalAnswer = fallbackAnswer;
        String source = "GROUNDED_RULE_ENGINE";

        if (isLlmConfigured()) {
            Optional<String> llmReply = callLlm(request.question(), facts);
            if (llmReply.isPresent()) {
                finalAnswer = llmReply.get();
                source = "LLM_GROUNDED";
            }
        }

        return new SupportDtos.SupportAskResponse(
                finalAnswer,
                true,
                true,
                order.getId(),
                order.getStatus().name(),
                order.getPaymentStatus().name(),
                eta.etaMinutes(),
                delayReason,
                order.getAssignedRiderId(),
                rider != null ? rider.online() : null,
                toolsUsed,
                source,
                facts
        );
    }

    private Map<String, Object> buildFactsMap(Order order,
                                              SupportToolService.RiderSnapshot rider,
                                              SupportToolService.DispatchSnapshot dispatch,
                                              EtaService.EtaEstimate eta,
                                              DelayReason delayReason,
                                              Instant now) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("order_id", order.getId().toString());
        facts.put("status", order.getStatus().name());
        facts.put("payment_status", order.getPaymentStatus().name());
        facts.put("total", order.getTotal());
        facts.put("delay_reason", delayReason.name());
        facts.put("has_active_dispatch_offer", dispatch.hasActivePendingOffer());
        facts.put("attempted_riders", dispatch.attemptedRidersCount());
        if (order.getCreatedAt() != null) {
            facts.put("age_minutes", Duration.between(order.getCreatedAt(), now).toMinutes());
        }
        if (eta.etaMinutes() != null) {
            facts.put("eta_minutes", eta.etaMinutes());
        }
        if (eta.distanceKm() != null) {
            facts.put("remaining_distance_km", eta.distanceKm());
        }
        if (rider != null) {
            facts.put("rider_id", rider.id().toString());
            facts.put("rider_online", rider.online());
            if (rider.lat() != null && rider.lng() != null) {
                facts.put("rider_lat", rider.lat());
                facts.put("rider_lng", rider.lng());
            }
            if (rider.lastSeenAt() != null) {
                facts.put("rider_last_seen_seconds_ago", Duration.between(rider.lastSeenAt(), now).toSeconds());
            }
        }
        if (order.getCancellationReason() != null) {
            facts.put("cancellation_reason", order.getCancellationReason());
        }
        return facts;
    }

    private String buildGroundedAnswer(String question,
                                       Order order,
                                       SupportToolService.RiderSnapshot rider,
                                       SupportToolService.DispatchSnapshot dispatch,
                                       EtaService.EtaEstimate eta,
                                       DelayReason delayReason,
                                       Instant now) {
        StringBuilder sb = new StringBuilder();
        sb.append("Order ").append(order.getId()).append(" is currently ").append(order.getStatus()).append(".");

        switch (order.getStatus()) {
            case PLACED -> {
                if (delayReason == DelayReason.PAYMENT_PENDING) {
                    sb.append(" Payment status is ").append(order.getPaymentStatus())
                            .append(", so the restaurant cannot accept the order until payment succeeds.");
                } else {
                    sb.append(" Payment has succeeded and we are waiting for the restaurant to accept your order.");
                }
            }
            case ACCEPTED -> sb.append(" The restaurant is preparing your food.");
            case READY -> {
                if (order.getAssignedRiderId() == null) {
                    if (dispatch.hasActivePendingOffer()) {
                        sb.append(" Your food is ready and we have sent a delivery offer to a nearby rider.");
                    } else {
                        sb.append(" Your food is ready, and we are actively searching for the nearest available rider.");
                    }
                } else {
                    sb.append(" Your food is ready and assigned to rider ").append(order.getAssignedRiderId())
                            .append(" who is heading to pick it up.");
                }
            }
            case PICKED_UP -> sb.append(" Your rider has picked up the order and is on the way to your delivery location.");
            case DELIVERED -> sb.append(" Your order has been delivered.");
            case CANCELLED -> sb.append(" Cancellation reason: ")
                    .append(order.getCancellationReason() != null ? order.getCancellationReason() : "not specified")
                    .append(".");
        }

        if (rider != null && order.getStatus() != OrderStatus.DELIVERED && order.getStatus() != OrderStatus.CANCELLED) {
            if (rider.online() && rider.lat() != null && rider.lng() != null) {
                long secsAgo = rider.lastSeenAt() != null
                        ? Math.max(0, Duration.between(rider.lastSeenAt(), now).toSeconds())
                        : 0;
                sb.append(String.format(" Last live rider location: (%.4f, %.4f), updated %ds ago.",
                        rider.lat(), rider.lng(), secsAgo));
            } else {
                sb.append(" The assigned rider is currently offline (no ping within the last 60 seconds).");
            }
        }

        if (eta.etaMinutes() != null && order.getStatus() != OrderStatus.DELIVERED && order.getStatus() != OrderStatus.CANCELLED) {
            sb.append(" Estimated arrival: ").append(eta.etaMinutes()).append(" minute(s)");
            if (eta.distanceKm() != null) {
                sb.append(" (approx. ").append(eta.distanceKm()).append(" km remaining)");
            }
            sb.append(".");
        }

        String lowerQ = question != null ? question.toLowerCase() : "";
        boolean asksWhyLate = lowerQ.contains("late") || lowerQ.contains("delay") || lowerQ.contains("why");
        if (asksWhyLate || delayReason != DelayReason.NONE) {
            sb.append(" Delay classification: ").append(delayReason).append(" — ")
                    .append(describeDelayReason(delayReason));
        }

        return sb.toString();
    }

    private String describeDelayReason(DelayReason reason) {
        return switch (reason) {
            case NONE -> "The order is currently progressing normally.";
            case ORDER_NOT_FOUND -> "No matching order was found.";
            case CANCELLED -> "The order was cancelled.";
            case PAYMENT_PENDING -> "Order acceptance is waiting for confirmed payment.";
            case RESTAURANT_PREP_DELAY -> "Kitchen preparation is taking longer than expected.";
            case NO_RIDER_AVAILABLE -> "No eligible online rider with spare capacity is currently available nearby.";
            case OFFER_TIMEOUT_CHURN -> "Multiple nearby riders missed or rejected offers; dispatch is trying the next rider.";
            case AWAITING_PICKUP -> "A rider is assigned, but pickup from the restaurant is delayed.";
            case RIDER_OFFLINE -> "The assigned rider has not sent a live GPS ping for over 60 seconds.";
            case TRAFFIC_OR_DISTANCE -> "Delivery transit is taking longer than the normal threshold.";
            case UNKNOWN -> "Delay cause could not be narrowed down from current telemetry.";
        };
    }

    private boolean isLlmConfigured() {
        String key = properties.getSupport().getLlmApiKey();
        String url = properties.getSupport().getLlmApiUrl();
        return key != null && !key.isBlank() && url != null && !url.isBlank();
    }

    private Optional<String> callLlm(String question, Map<String, Object> facts) {
        try {
            String factsJson = objectMapper.writeValueAsString(facts);
            Map<String, Object> payload = Map.of(
                    "model", properties.getSupport().getLlmModel(),
                    "temperature", 0.0,
                    "messages", List.of(
                            Map.of("role", "system", "content",
                                    "You are Tomato Live support. Answer ONLY using the JSON facts from backend tool calls. "
                                            + "Never invent an order status, rider location, or ETA."),
                            Map.of("role", "user", "content",
                                    "Facts: " + factsJson + "\nCustomer question: " + question)
                    )
            );
            String response = restClientBuilder.build()
                    .post()
                    .uri(properties.getSupport().getLlmApiUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + properties.getSupport().getLlmApiKey())
                    .body(payload)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(response);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isMissingNode() && !content.asText().isBlank()) {
                return Optional.of(content.asText().trim());
            }
        } catch (Exception ex) {
            log.warn("LLM support call failed, falling back to grounded rule engine: {}", ex.getMessage());
        }
        return Optional.empty();
    }
}
