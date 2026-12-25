package com.tomato.live.order;

import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
@Tag(name = "Orders", description = "Idempotent order creation, lookup, and state machine transitions")
public class OrderController {

    private final OrderService orderService;

    @PostMapping
    @Operation(summary = "Create an order idempotently (requires Idempotency-Key header)")
    public ResponseEntity<OrderDtos.OrderResponse> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OrderDtos.CreateOrderRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        OrderDtos.CreateOrderResult result = orderService.createOrder(request, idempotencyKey, user);
        if (result.replayed()) {
            return ResponseEntity.ok()
                    .header("Idempotent-Replay", "true")
                    .body(result.order());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.order());
    }

    @GetMapping
    @Operation(summary = "List orders scoped to the authenticated user's role and identity")
    public ResponseEntity<List<OrderDtos.OrderResponse>> listOrders(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(orderService.listOrders(user));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get order details including id, status, and total")
    public ResponseEntity<OrderDtos.OrderResponse> getOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(orderService.getOrder(id, user));
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Transition order status following legal state machine rules")
    public ResponseEntity<OrderDtos.OrderResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody OrderDtos.UpdateOrderStatusRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(orderService.updateStatus(id, request, user));
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Get order status transition history")
    public ResponseEntity<List<OrderDtos.OrderHistoryResponse>> getHistory(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(orderService.getOrderHistory(id, user));
    }

    @GetMapping("/{id}/status")
    @Operation(summary = "Get current order status and dispatch diagnostics")
    public ResponseEntity<java.util.Map<String, Object>> getOrderStatus(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        OrderDtos.OrderResponse order = orderService.getOrder(id, user);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("id", order.id());
        body.put("status", order.status());
        body.put("payment_status", order.paymentStatus());
        body.put("assigned_rider_id", order.assignedRiderId());
        body.put("estimated_eta_minutes", order.estimatedEtaMinutes());
        body.put("dispatch_failure_reason", order.dispatchFailureReason());
        body.put("dispatch_attempts", order.dispatchAttempts());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/{id}/ready")
    @Operation(summary = "Mark an ACCEPTED order READY for pickup and trigger async dispatch")
    public ResponseEntity<OrderDtos.OrderResponse> markReady(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(orderService.updateStatus(
                id, new OrderDtos.UpdateOrderStatusRequest(OrderStatus.READY, "Marked ready for pickup"), user));
    }
}
