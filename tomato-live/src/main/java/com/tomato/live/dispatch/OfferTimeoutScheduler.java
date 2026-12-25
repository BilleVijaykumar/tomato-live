package com.tomato.live.dispatch;

import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Handles:
 * 1) Expiring pending offers past the 30-second window and enqueueing reassignment.
 * 2) Re-enqueueing READY unassigned orders with no active pending offer (safety net).
 * 3) Immediate reassignment when a rider rejects or accepts past timeout.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OfferTimeoutScheduler {

    private final DeliveryOfferRepository offerRepository;
    private final OrderRepository orderRepository;
    private final DispatchProducer dispatchProducer;

    @Scheduled(fixedDelayString = "${tomato.dispatch.sweep-interval-ms:2000}")
    public void sweepExpiredOffersAndUnassignedOrders() {
        List<UUID> expiredOrderIds = expireTimedOutOffers();
        for (UUID orderId : expiredOrderIds) {
            dispatchProducer.enqueueDispatch(orderId, "OFFER_TIMEOUT");
        }

        Instant now = Instant.now();
        List<Order> unassignedReady = orderRepository.findUnassignedReadyOrders();
        for (Order order : unassignedReady) {
            boolean hasActiveOffer = offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                    order.getId(), OfferStatus.PENDING, now);
            if (!hasActiveOffer) {
                dispatchProducer.enqueueDispatch(order.getId(), "UNASSIGNED_SWEEP");
            }
        }
    }

    @Transactional
    public List<UUID> expireTimedOutOffers() {
        Instant now = Instant.now();
        List<DeliveryOffer> expired = offerRepository.findExpiredPendingOffers(now);
        for (DeliveryOffer offer : expired) {
            offer.setStatus(OfferStatus.EXPIRED);
            offer.setRespondedAt(now);
            log.info("Expired offer id={} orderId={} riderId={}",
                    offer.getId(), offer.getOrderId(), offer.getRiderId());
        }
        return expired.stream().map(DeliveryOffer::getOrderId).distinct().toList();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOfferRejected(DispatchService.OfferRejectedEvent event) {
        dispatchProducer.enqueueDispatch(event.orderId(), "OFFER_REJECTED");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOfferExpiredOnAccept(DispatchService.OfferExpiredRedispatchEvent event) {
        dispatchProducer.enqueueDispatch(event.orderId(), "OFFER_EXPIRED_ON_ACCEPT");
    }
}
