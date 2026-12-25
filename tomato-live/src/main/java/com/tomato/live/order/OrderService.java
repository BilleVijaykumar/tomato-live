package com.tomato.live.order;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.user.Role;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final PlatformTransactionManager transactionManager;

    public OrderDtos.CreateOrderResult createOrder(OrderDtos.CreateOrderRequest request,
                                                   String idempotencyKey,
                                                   AuthenticatedUser user) {
        if (!user.isAdmin() && !user.hasRole(Role.CUSTOMER)) {
            throw ApiException.forbidden("FORBIDDEN", "Only CUSTOMER or ADMIN can place orders");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw ApiException.badRequest("MISSING_IDEMPOTENCY_KEY",
                    "Idempotency-Key header is required");
        }
        String trimmedKey = idempotencyKey.trim();
        if (trimmedKey.length() > 128) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be at most 128 characters");
        }

        UUID customerId = user.userId();
        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> ApiException.notFound("RESTAURANT_NOT_FOUND",
                        "Restaurant not found: " + request.restaurantId()));
        if (!restaurant.isOpen()) {
            throw ApiException.conflict("RESTAURANT_CLOSED", "Restaurant is currently closed");
        }

        double deliveryLat = request.deliveryLat() != null ? request.deliveryLat() : restaurant.getLat() + 0.015;
        double deliveryLng = request.deliveryLng() != null ? request.deliveryLng() : restaurant.getLng() + 0.015;
        GeoUtils.validateCoordinates(deliveryLat, deliveryLng);

        List<OrderItem> items = buildOrderItems(request);
        BigDecimal total = computeAndValidateTotal(request, items);
        String requestHash = hashRequest(restaurant.getId(), total, deliveryLat, deliveryLng, items);

        Optional<Order> existingOpt = orderRepository.findByCustomerIdAndIdempotencyKey(customerId, trimmedKey);
        if (existingOpt.isPresent()) {
            return handleReplay(existingOpt.get(), requestHash);
        }

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            Order created = txTemplate.execute(status -> {
                Order order = Order.builder()
                        .customerId(customerId)
                        .restaurantId(restaurant.getId())
                        .idempotencyKey(trimmedKey)
                        .requestHash(requestHash)
                        .status(OrderStatus.PLACED)
                        .paymentStatus(PaymentStatus.PENDING)
                        .total(total)
                        .deliveryLat(deliveryLat)
                        .deliveryLng(deliveryLng)
                        .deliveryAddress(request.deliveryAddress())
                        .items(items)
                        .estimatedEtaMinutes(restaurant.getAvgPrepMinutes() + 10)
                        .build();
                order = orderRepository.save(order);

                recordHistory(order.getId(), null, OrderStatus.PLACED, user.userId(),
                        user.role().name(), "Order placed");
                return order;
            });

            log.info("Created order id={} customerId={} restaurantId={} total={}",
                    created.getId(), customerId, restaurant.getId(), total);
            return new OrderDtos.CreateOrderResult(OrderDtos.OrderResponse.from(created), false);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate request won the race on (customer_id, idempotency_key)
            Order existing = orderRepository.findByCustomerIdAndIdempotencyKey(customerId, trimmedKey)
                    .orElseThrow(() -> ex);
            return handleReplay(existing, requestHash);
        }
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderResponse> listOrders(AuthenticatedUser user) {
        List<Order> orders;
        if (user.isAdmin()) {
            orders = orderRepository.findTop100ByOrderByCreatedAtDesc();
        } else if (user.hasRole(Role.CUSTOMER)) {
            orders = orderRepository.findByCustomerIdOrderByCreatedAtDesc(user.userId());
        } else if (user.hasRole(Role.RESTAURANT)) {
            orders = orderRepository.findByRestaurantIdOrderByCreatedAtDesc(user.effectiveActorId());
        } else if (user.hasRole(Role.RIDER)) {
            orders = orderRepository.findByAssignedRiderIdOrderByCreatedAtDesc(user.effectiveActorId());
        } else {
            throw ApiException.forbidden("FORBIDDEN", "You do not have permission to list orders");
        }
        return orders.stream().map(OrderDtos.OrderResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public OrderDtos.OrderResponse getOrder(UUID orderId, AuthenticatedUser user) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
        authorizeOrderRead(order, user);
        return OrderDtos.OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderHistoryResponse> getOrderHistory(UUID orderId, AuthenticatedUser user) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
        authorizeOrderRead(order, user);
        return historyRepository.findByOrderIdOrderByChangedAtAsc(orderId).stream()
                .map(OrderDtos.OrderHistoryResponse::from)
                .toList();
    }

    @Transactional
    public OrderDtos.OrderResponse updateStatus(UUID orderId,
                                                OrderDtos.UpdateOrderStatusRequest request,
                                                AuthenticatedUser user) {
        // Lock order FIRST (global lock ordering: Order -> Rider -> Offer)
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));

        OrderStatus from = order.getStatus();
        OrderStatus to = request.status();

        // Authorize actor role & ownership BEFORE validating transition so unauthorized callers
        // always receive 403 Forbidden instead of leaking order state via 409 Conflict.
        authorizeOrderActor(order, to, user);
        OrderStateMachine.assertCanTransition(from, to);
        authorizeStatusTransition(order, from, to, user);

        if (to == OrderStatus.ACCEPTED && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            throw ApiException.conflict("PAYMENT_REQUIRED",
                    "Order cannot be accepted before payment has succeeded");
        }

        Instant now = Instant.now();
        UUID previousRiderId = order.getAssignedRiderId();

        order.setStatus(to);
        switch (to) {
            case ACCEPTED -> order.setAcceptedAt(now);
            case READY -> order.setReadyAt(now);
            case PICKED_UP -> order.setPickedUpAt(now);
            case DELIVERED -> {
                order.setDeliveredAt(now);
                order.setEstimatedEtaMinutes(0);
                releaseRiderCapacity(previousRiderId);
            }
            case CANCELLED -> {
                order.setCancelledAt(now);
                order.setCancellationReason(request.reason() != null ? request.reason().trim() : "Cancelled by " + user.role());
                order.setAssignedRiderId(null);
                releaseRiderCapacity(previousRiderId);
            }
            default -> {
            }
        }

        recordHistory(order.getId(), from, to, user.userId(), user.role().name(), request.reason());

        eventPublisher.publishEvent(new OrderEvents.OrderStatusChangedEvent(
                order.getId(), from, to, order.getAssignedRiderId(), now, request.reason()));

        if (to == OrderStatus.READY) {
            Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId())
                    .orElseThrow(() -> ApiException.notFound("RESTAURANT_NOT_FOUND",
                            "Restaurant not found: " + order.getRestaurantId()));
            eventPublisher.publishEvent(new OrderEvents.OrderReadyEvent(
                    order.getId(), restaurant.getId(), restaurant.getLat(), restaurant.getLng()));
        } else if (to == OrderStatus.CANCELLED) {
            eventPublisher.publishEvent(new OrderEvents.OrderCancelledEvent(order.getId(), previousRiderId));
        }

        log.info("Order id={} transitioned {} -> {} by role={}", orderId, from, to, user.role());
        return OrderDtos.OrderResponse.from(order);
    }

    public void authorizeOrderRead(Order order, AuthenticatedUser user) {
        if (user.isAdmin()) {
            return;
        }
        if (user.hasRole(Role.CUSTOMER) && order.getCustomerId().equals(user.userId())) {
            return;
        }
        if (user.hasRole(Role.RESTAURANT) && order.getRestaurantId().equals(user.effectiveActorId())) {
            return;
        }
        if (user.hasRole(Role.RIDER) && user.effectiveActorId().equals(order.getAssignedRiderId())) {
            return;
        }
        throw ApiException.forbidden("FORBIDDEN", "You do not have access to this order");
    }

    private void authorizeOrderActor(Order order, OrderStatus to, AuthenticatedUser user) {
        if (user.isAdmin()) {
            return;
        }
        switch (to) {
            case ACCEPTED, READY -> {
                if (!user.hasRole(Role.RESTAURANT) || !order.getRestaurantId().equals(user.effectiveActorId())) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "Only the restaurant owning this order or ADMIN can mark it " + to);
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (!user.hasRole(Role.RIDER) || !user.effectiveActorId().equals(order.getAssignedRiderId())) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "Only the assigned rider or ADMIN can mark this order " + to);
                }
            }
            case CANCELLED -> {
                boolean isCustomerOwner = user.hasRole(Role.CUSTOMER)
                        && order.getCustomerId().equals(user.userId());
                boolean isRestaurantOwner = user.hasRole(Role.RESTAURANT)
                        && order.getRestaurantId().equals(user.effectiveActorId());
                if (!isCustomerOwner && !isRestaurantOwner) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "You are not authorized to cancel this order");
                }
            }
            default -> throw ApiException.forbidden("FORBIDDEN", "Unauthorized transition");
        }
    }

    private void authorizeStatusTransition(Order order, OrderStatus from, OrderStatus to, AuthenticatedUser user) {
        if (user.isAdmin()) {
            return;
        }
        switch (to) {
            case ACCEPTED, READY -> {
                if (!user.hasRole(Role.RESTAURANT) || !order.getRestaurantId().equals(user.effectiveActorId())) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "Only the restaurant owning this order or ADMIN can mark it " + to);
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (!user.hasRole(Role.RIDER) || !user.effectiveActorId().equals(order.getAssignedRiderId())) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "Only the assigned rider or ADMIN can mark this order " + to);
                }
            }
            case CANCELLED -> {
                boolean isCustomer = user.hasRole(Role.CUSTOMER)
                        && order.getCustomerId().equals(user.userId())
                        && (from == OrderStatus.PLACED || from == OrderStatus.ACCEPTED);
                boolean isRestaurant = user.hasRole(Role.RESTAURANT)
                        && order.getRestaurantId().equals(user.effectiveActorId());
                if (!isCustomer && !isRestaurant) {
                    throw ApiException.forbidden("FORBIDDEN",
                            "You are not authorized to cancel this order in status " + from);
                }
            }
            default -> throw ApiException.forbidden("FORBIDDEN", "Unauthorized transition");
        }
    }

    private void releaseRiderCapacity(UUID riderId) {
        if (riderId == null) {
            return;
        }
        riderRepository.findByIdForUpdate(riderId).ifPresent(rider -> {
            int updated = Math.max(0, rider.getActiveOrderCount() - 1);
            rider.setActiveOrderCount(updated);
            log.debug("Released rider capacity riderId={} activeOrderCount={}", riderId, updated);
        });
    }

    private void recordHistory(UUID orderId, OrderStatus from, OrderStatus to,
                               UUID userId, String role, String reason) {
        historyRepository.save(OrderStatusHistory.builder()
                .orderId(orderId)
                .fromStatus(from)
                .toStatus(to)
                .changedByUserId(userId)
                .changedByRole(role)
                .reason(reason)
                .changedAt(Instant.now())
                .build());
    }

    private OrderDtos.CreateOrderResult handleReplay(Order existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency-Key was already used with a different order payload");
        }
        log.info("Idempotent replay for order id={} key={}", existing.getId(), existing.getIdempotencyKey());
        return new OrderDtos.CreateOrderResult(OrderDtos.OrderResponse.from(existing), true);
    }

    private List<OrderItem> buildOrderItems(OrderDtos.CreateOrderRequest request) {
        List<OrderItem> items = new ArrayList<>();
        if (request.items() != null) {
            for (OrderDtos.OrderItemRequest item : request.items()) {
                items.add(OrderItem.builder()
                        .name(item.name().trim())
                        .quantity(item.quantity())
                        .unitPrice(item.unitPrice().setScale(2, RoundingMode.HALF_UP))
                        .build());
            }
        }
        return items;
    }

    private BigDecimal computeAndValidateTotal(OrderDtos.CreateOrderRequest request, List<OrderItem> items) {
        if (items.isEmpty()) {
            if (request.total() == null || request.total().compareTo(BigDecimal.ZERO) <= 0) {
                throw ApiException.badRequest("INVALID_ORDER",
                        "Provide at least one item or a positive order total");
            }
            return request.total().setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal computed = items.stream()
                .map(i -> i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        if (request.total() != null) {
            BigDecimal supplied = request.total().setScale(2, RoundingMode.HALF_UP);
            if (supplied.subtract(computed).abs().compareTo(new BigDecimal("0.01")) > 0) {
                throw ApiException.badRequest("TOTAL_MISMATCH",
                        "Provided total (" + supplied + ") does not match computed items total (" + computed + ")");
            }
        }
        return computed;
    }

    private String hashRequest(UUID restaurantId, BigDecimal total, double lat, double lng, List<OrderItem> items) {
        StringBuilder canonical = new StringBuilder();
        canonical.append(restaurantId).append('|')
                .append(total.toPlainString()).append('|')
                .append(GeoUtils.round(lat, 6)).append('|')
                .append(GeoUtils.round(lng, 6)).append('|');
        items.stream()
                .sorted(Comparator.comparing(OrderItem::getName)
                        .thenComparingInt(OrderItem::getQuantity)
                        .thenComparing(OrderItem::getUnitPrice))
                .forEach(i -> canonical.append(i.getName()).append(':')
                        .append(i.getQuantity()).append(':')
                        .append(i.getUnitPrice().toPlainString()).append(';'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
