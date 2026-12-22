package com.tomato.live.tracking;

import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.OfferDtos;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderService;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
@RequiredArgsConstructor
@Slf4j
public class SseTrackingService {

    private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutes

    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final EtaService etaService;
    private final JdbcTemplate jdbcTemplate;

    public SseEmitter subscribe(UUID orderId, AuthenticatedUser user) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
        orderService.authorizeOrderRead(order, user);

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> removeEmitter(orderId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        EtaService.EtaEstimate estimate = etaService.estimateEta(order, null, null);
        TrackingEvent snapshot = new TrackingEvent(
                "snapshot",
                order.getId(),
                order.getStatus(),
                order.getAssignedRiderId(),
                estimate.riderLat(),
                estimate.riderLng(),
                estimate.distanceKm(),
                estimate.etaMinutes(),
                "Subscribed to live tracking",
                Instant.now()
        );
        sendToEmitter(orderId, emitter, "snapshot", snapshot);

        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            emitter.complete();
        }
        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderEvents.OrderStatusChangedEvent event) {
        if (!hasSubscribers(event.orderId())) {
            return;
        }
        orderRepository.findById(event.orderId()).ifPresent(order -> {
            EtaService.EtaEstimate estimate = etaService.estimateEta(order, null, null);
            updateEtaQuietly(order.getId(), estimate.etaMinutes());
            TrackingEvent payload = new TrackingEvent(
                    "status",
                    order.getId(),
                    order.getStatus(),
                    order.getAssignedRiderId(),
                    estimate.riderLat(),
                    estimate.riderLng(),
                    estimate.distanceKm(),
                    estimate.etaMinutes(),
                    event.reason() != null ? event.reason() : "Order status updated to " + order.getStatus(),
                    event.changedAt()
            );
            broadcast(order.getId(), "status", payload);
            if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
                completeOrderEmitters(order.getId());
            }
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderAssigned(OfferDtos.OrderAssignedEvent event) {
        if (!hasSubscribers(event.orderId())) {
            return;
        }
        orderRepository.findById(event.orderId()).ifPresent(order -> {
            EtaService.EtaEstimate estimate = etaService.estimateEta(order, event.riderLat(), event.riderLng());
            updateEtaQuietly(order.getId(), estimate.etaMinutes());
            TrackingEvent payload = new TrackingEvent(
                    "rider_assigned",
                    order.getId(),
                    order.getStatus(),
                    event.riderId(),
                    estimate.riderLat(),
                    estimate.riderLng(),
                    estimate.distanceKm(),
                    estimate.etaMinutes(),
                    "Rider assigned to your order",
                    event.assignedAt()
            );
            broadcast(order.getId(), "rider_assigned", payload);
        });
    }

    @EventListener
    public void onRiderLocationUpdated(LocationDtos.RiderLocationUpdatedEvent event) {
        if (emittersByOrder.isEmpty()) {
            return;
        }
        List<Order> activeOrders = orderRepository.findActiveOrdersForRider(event.riderId());
        for (Order order : activeOrders) {
            if (!hasSubscribers(order.getId())) {
                continue;
            }
            EtaService.EtaEstimate estimate = etaService.estimateEta(order, event.lat(), event.lng());
            updateEtaQuietly(order.getId(), estimate.etaMinutes());
            TrackingEvent payload = new TrackingEvent(
                    "location",
                    order.getId(),
                    order.getStatus(),
                    event.riderId(),
                    event.lat(),
                    event.lng(),
                    estimate.distanceKm(),
                    estimate.etaMinutes(),
                    null,
                    event.recordedAt()
            );
            broadcast(order.getId(), "location", payload);
        }
    }

    @Scheduled(fixedDelay = 25000)
    public void sendHeartbeats() {
        emittersByOrder.forEach((orderId, emitters) -> {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (IOException | IllegalStateException ex) {
                    removeEmitter(orderId, emitter);
                }
            }
        });
    }

    public int activeSubscriberCount(UUID orderId) {
        List<SseEmitter> list = emittersByOrder.get(orderId);
        return list != null ? list.size() : 0;
    }

    private boolean hasSubscribers(UUID orderId) {
        List<SseEmitter> list = emittersByOrder.get(orderId);
        return list != null && !list.isEmpty();
    }

    private void broadcast(UUID orderId, String eventName, TrackingEvent payload) {
        List<SseEmitter> emitters = emittersByOrder.get(orderId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            sendToEmitter(orderId, emitter, eventName, payload);
        }
    }

    private void sendToEmitter(UUID orderId, SseEmitter emitter, String eventName, TrackingEvent payload) {
        try {
            emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(payload));
        } catch (IOException | IllegalStateException ex) {
            removeEmitter(orderId, emitter);
        }
    }

    private void completeOrderEmitters(UUID orderId) {
        List<SseEmitter> removed = emittersByOrder.remove(orderId);
        if (removed != null) {
            for (SseEmitter emitter : removed) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void removeEmitter(UUID orderId, SseEmitter emitter) {
        emittersByOrder.computeIfPresent(orderId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }

    private void updateEtaQuietly(UUID orderId, Integer etaMinutes) {
        if (etaMinutes == null) {
            return;
        }
        try {
            jdbcTemplate.update("UPDATE orders SET estimated_eta_minutes = ? WHERE id = ?", etaMinutes, orderId);
        } catch (Exception ex) {
            log.debug("Failed to persist ETA update for orderId={}: {}", orderId, ex.getMessage());
        }
    }
}
