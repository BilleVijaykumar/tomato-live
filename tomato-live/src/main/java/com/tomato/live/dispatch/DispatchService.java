package com.tomato.live.dispatch;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.LocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderEvents;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.Rider;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderService;
import com.tomato.live.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class DispatchService {

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final DeliveryOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final RiderService riderService;
    private final AppProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final PlatformTransactionManager transactionManager;

    /**
     * Dispatches a single READY unassigned order to the best eligible nearby rider.
     * Safe under parallel invocations via pessimistic row locking on the order row
     * plus partial unique indexes in PostgreSQL.
     */
    @Transactional
    public Optional<DeliveryOffer> dispatchOrder(UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRiderId() != null) {
            return Optional.empty();
        }

        Instant now = Instant.now();

        // Expire any stale pending offers for this order before checking active ones
        List<DeliveryOffer> pendingOffers = offerRepository.findPendingOffersForOrder(orderId);
        boolean hasFreshPending = false;
        for (DeliveryOffer pending : pendingOffers) {
            if (pending.isExpired(now)) {
                pending.setStatus(OfferStatus.EXPIRED);
                pending.setRespondedAt(now);
            } else {
                hasFreshPending = true;
            }
        }
        if (hasFreshPending) {
            return Optional.empty();
        }

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        if (restaurant == null) {
            recordDispatchFailure(order, "RESTAURANT_NOT_FOUND");
            log.warn("Cannot dispatch orderId={} because restaurantId={} was not found", orderId, order.getRestaurantId());
            return Optional.empty();
        }
        if (!GeoUtils.isValidCoordinates(restaurant.getLat(), restaurant.getLng())) {
            recordDispatchFailure(order, "INVALID_RESTAURANT_LOCATION");
            log.warn("Cannot dispatch orderId={} because restaurantId={} has invalid coordinates", orderId, restaurant.getId());
            return Optional.empty();
        }

        Set<UUID> excludedRiders = offerRepository.findExcludedRiderIdsForOrder(orderId);
        SelectionOutcome outcome = selectBestRider(order, restaurant, excludedRiders, now);
        if (outcome.selection == null) {
            recordDispatchFailure(order, outcome.failureReason);
            log.debug("No eligible rider currently available for orderId={} reason={}", orderId, outcome.failureReason);
            return Optional.empty();
        }

        CandidateSelection selection = outcome.selection;
        order.setDispatchFailureReason(null);
        order.setDispatchAttempts(order.getDispatchAttempts() + 1);

        Instant expiresAt = now.plusSeconds(properties.getDispatch().getOfferTimeoutSeconds());
        DeliveryOffer offer = DeliveryOffer.builder()
                .orderId(order.getId())
                .riderId(selection.rider.getId())
                .status(OfferStatus.PENDING)
                .distanceKm(GeoUtils.round(selection.distanceKm, 3))
                .batched(selection.batched)
                .offeredAt(now)
                .expiresAt(expiresAt)
                .build();

        try {
            offer = offerRepository.saveAndFlush(offer);
            log.info("Created offer id={} orderId={} riderId={} distKm={} batched={} expiresAt={}",
                    offer.getId(), orderId, selection.rider.getId(),
                    offer.getDistanceKm(), offer.isBatched(), expiresAt);
            return Optional.of(offer);
        } catch (DataIntegrityViolationException ex) {
            // Another concurrent worker won the partial unique index race
            log.debug("Concurrent offer race prevented by DB constraint for orderId={}", orderId);
            return Optional.empty();
        }
    }

    @Transactional(readOnly = true)
    public OfferDtos.RiderOffersResponse getPendingOffersForRider(UUID riderId, AuthenticatedUser user) {
        riderService.verifyRiderAccess(riderId, user);
        List<DeliveryOffer> pending = offerRepository
                .findActivePendingOffersForRider(riderId, Instant.now());
        if (pending.isEmpty()) {
            return new OfferDtos.RiderOffersResponse(List.of());
        }

        // Batch-load orders and restaurants (avoids N+1 queries)
        Set<UUID> orderIds = pending.stream().map(DeliveryOffer::getOrderId).collect(java.util.stream.Collectors.toSet());
        Map<UUID, Order> ordersById = new HashMap<>();
        Set<UUID> restaurantIds = new java.util.HashSet<>();
        for (Order o : orderRepository.findAllById(orderIds)) {
            ordersById.put(o.getId(), o);
            restaurantIds.add(o.getRestaurantId());
        }

        Map<UUID, Restaurant> restaurantsById = new HashMap<>();
        if (!restaurantIds.isEmpty()) {
            for (Restaurant r : restaurantRepository.findAllById(restaurantIds)) {
                restaurantsById.put(r.getId(), r);
            }
        }

        List<OfferDtos.OfferItem> offers = pending.stream()
                .map(offer -> {
                    Order order = ordersById.get(offer.getOrderId());
                    Restaurant restaurant = order != null ? restaurantsById.get(order.getRestaurantId()) : null;
                    Double deliveryDistKm = null;
                    if (order != null && restaurant != null
                            && GeoUtils.isValidCoordinates(restaurant.getLat(), restaurant.getLng())
                            && GeoUtils.isValidCoordinates(order.getDeliveryLat(), order.getDeliveryLng())) {
                        deliveryDistKm = GeoUtils.round(
                                GeoUtils.distanceKm(restaurant.getLat(), restaurant.getLng(),
                                        order.getDeliveryLat(), order.getDeliveryLng()),
                                2);
                    }
                    return OfferDtos.OfferItem.from(offer, order, restaurant, deliveryDistKm);
                })
                .toList();
        return new OfferDtos.RiderOffersResponse(offers);
    }

    /**
     * Atomically accepts a delivery offer.
     * Strict global lock ordering prevents deadlocks: Order -> Rider -> Offer.
     * Zero double assignment and strict capacity bounds are guaranteed.
     */
    public OfferDtos.AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId, AuthenticatedUser user) {
        riderService.verifyRiderAccess(riderId, user);

        DeliveryOffer lookup = offerRepository.findById(offerId)
                .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "Offer not found: " + offerId));
        if (!lookup.getRiderId().equals(riderId)) {
            throw ApiException.forbidden("FORBIDDEN", "This offer does not belong to rider " + riderId);
        }

        UUID orderId = lookup.getOrderId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        AcceptOutcome outcome = tx.execute(status -> {
            // Lock Order FIRST, then Rider, then Offer
            Order order = orderRepository.findByIdForUpdate(orderId)
                    .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
            Rider rider = riderRepository.findByIdForUpdate(riderId)
                    .orElseThrow(() -> ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + riderId));
            DeliveryOffer offer = offerRepository.findByIdForUpdate(offerId)
                    .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "Offer not found: " + offerId));

            Instant now = Instant.now();

            // Idempotent replay if already accepted by this rider
            if (offer.getStatus() == OfferStatus.ACCEPTED && riderId.equals(order.getAssignedRiderId())) {
                return AcceptOutcome.success(new OfferDtos.AcceptOfferResponse(
                        offer.getId(), order.getId(), rider.getId(), offer.getStatus(),
                        order.getStatus().name(), rider.getActiveOrderCount(), rider.getCapacity(),
                        offer.isBatched(), order.getAssignedAt()
                ));
            }

            if (offer.getStatus() == OfferStatus.EXPIRED) {
                return AcceptOutcome.error(ApiException.conflict("OFFER_EXPIRED",
                        "This offer has expired and cannot be accepted"), false);
            }
            if (offer.getStatus() == OfferStatus.REJECTED || offer.getStatus() == OfferStatus.CANCELLED) {
                return AcceptOutcome.error(ApiException.conflict("OFFER_NOT_AVAILABLE",
                        "This offer is no longer available (status: " + offer.getStatus() + ")"), false);
            }

            // Timeout check (must commit EXPIRED status before returning 409!)
            if (offer.isExpired(now)) {
                offer.setStatus(OfferStatus.EXPIRED);
                offer.setRespondedAt(now);
                return AcceptOutcome.error(ApiException.conflict("OFFER_EXPIRED",
                        "Offer acceptance window (30s) has elapsed; order is being reassigned"), true);
            }

            if (order.getStatus() != OrderStatus.READY) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                return AcceptOutcome.error(ApiException.conflict("ORDER_NOT_READY",
                        "Order is no longer READY for pickup (status: " + order.getStatus() + ")"), false);
            }

            if (order.getAssignedRiderId() != null) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                return AcceptOutcome.error(ApiException.conflict("ORDER_ALREADY_ASSIGNED",
                        "Order has already been assigned to another rider"), false);
            }

            if (!rider.isAvailable() || !rider.isOnline()) {
                offer.setStatus(OfferStatus.CANCELLED);
                offer.setRespondedAt(now);
                order.setDispatchFailureReason(!rider.isOnline() ? "RIDER_WENT_OFFLINE" : "RIDER_BECAME_UNAVAILABLE");
                return AcceptOutcome.error(ApiException.conflict("RIDER_UNAVAILABLE",
                        !rider.isOnline()
                                ? "Rider is offline; order is being reassigned"
                                : "Rider is currently unavailable; order is being reassigned"), true);
            }

            if (rider.getActiveOrderCount() >= rider.getCapacity()) {
                return AcceptOutcome.error(ApiException.conflict("RIDER_CAPACITY_EXCEEDED",
                        "Rider is already at maximum capacity (" + rider.getCapacity() + ")"), false);
            }

            // Atomic assignment
            offer.setStatus(OfferStatus.ACCEPTED);
            offer.setRespondedAt(now);
            order.setAssignedRiderId(rider.getId());
            order.setAssignedAt(now);
            order.setDispatchFailureReason(null);
            rider.setActiveOrderCount(rider.getActiveOrderCount() + 1);

            offerRepository.cancelOtherPendingOffers(order.getId(), offer.getId(), now);

            eventPublisher.publishEvent(new OfferDtos.OrderAssignedEvent(
                    order.getId(), rider.getId(), rider.getLastLat(), rider.getLastLng(), now));

            log.info("Rider {} ACCEPTED offer {} for order {} (load {}/{}, batched={})",
                    rider.getId(), offer.getId(), order.getId(),
                    rider.getActiveOrderCount(), rider.getCapacity(), offer.isBatched());

            return AcceptOutcome.success(new OfferDtos.AcceptOfferResponse(
                    offer.getId(), order.getId(), rider.getId(), offer.getStatus(),
                    order.getStatus().name(), rider.getActiveOrderCount(), rider.getCapacity(),
                    offer.isBatched(), now
            ));
        });

        if (outcome.shouldRedispatch) {
            // Reassign immediately outside transaction
            dispatchOrderAsyncTrigger(orderId);
        }
        if (outcome.error != null) {
            throw outcome.error;
        }
        return outcome.response;
    }

    @Transactional
    public void rejectOffer(UUID riderId, UUID offerId, AuthenticatedUser user) {
        riderService.verifyRiderAccess(riderId, user);
        DeliveryOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "Offer not found: " + offerId));
        if (!offer.getRiderId().equals(riderId)) {
            throw ApiException.forbidden("FORBIDDEN", "This offer does not belong to rider " + riderId);
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw ApiException.conflict("OFFER_NOT_PENDING",
                    "Only PENDING offers can be rejected (current status: " + offer.getStatus() + ")");
        }
        offer.setStatus(OfferStatus.REJECTED);
        offer.setRespondedAt(Instant.now());
        log.info("Rider {} REJECTED offer {} for order {}", riderId, offerId, offer.getOrderId());
        eventPublisher.publishEvent(new OfferRejectedEvent(offer.getOrderId()));
    }

    @EventListener
    @Transactional
    public void onOrderCancelled(OrderEvents.OrderCancelledEvent event) {
        int cancelled = offerRepository.cancelAllPendingOffersForOrder(event.orderId(), Instant.now());
        if (cancelled > 0) {
            log.info("Cancelled {} pending offers for cancelled orderId={}", cancelled, event.orderId());
        }
    }

    private SelectionOutcome selectBestRider(Order order, Restaurant restaurant,
                                             Set<UUID> excludedRiders, Instant now) {
        List<Double> configuredRadii = properties.getDispatch().getSearchRadiiKm();
        List<Double> radii = (configuredRadii != null && !configuredRadii.isEmpty())
                ? configuredRadii.stream().filter(r -> r != null && r > 0).sorted().toList()
                : List.of(properties.getDispatch().getRadiusKm(), properties.getDispatch().getMaxRadiusKm());
        int limit = properties.getDispatch().getMaxCandidatesPerWave();

        String lastFailure = "NO_RIDERS_WITHIN_RADIUS";
        for (double radiusKm : radii) {
            SelectionOutcome attempt = findBestInRadius(order, restaurant, radiusKm, limit, excludedRiders, now);
            if (attempt.selection != null) {
                return attempt;
            }
            if (attempt.failureReason != null) {
                lastFailure = attempt.failureReason;
            }
        }
        return new SelectionOutcome(null, lastFailure);
    }

    private SelectionOutcome findBestInRadius(Order order, Restaurant restaurant, double radiusKm,
                                              int limit, Set<UUID> excludedRiders, Instant now) {
        List<LocationDtos.NearbyRider> nearby = locationStore.findNearbyOnlineRiders(
                restaurant.getLat(), restaurant.getLng(), radiusKm, limit, now);
        if (nearby.isEmpty()) {
            return new SelectionOutcome(null, "NO_RIDERS_WITHIN_RADIUS");
        }

        Map<UUID, Double> distanceByRider = new HashMap<>();
        for (LocationDtos.NearbyRider nr : nearby) {
            if (!excludedRiders.contains(nr.riderId())) {
                distanceByRider.put(nr.riderId(), nr.distanceKm());
            }
        }
        if (distanceByRider.isEmpty()) {
            return new SelectionOutcome(null, "ALL_RIDERS_EXCLUDED");
        }

        List<Rider> eligible = riderRepository.findEligibleByIds(distanceByRider.keySet());
        if (eligible.isEmpty()) {
            return new SelectionOutcome(null, "ALL_RIDERS_FULL_CAPACITY_OR_UNAVAILABLE");
        }

        // Balance parallel dispatches away from riders who already have pending offers
        List<UUID> eligibleIds = eligible.stream().map(Rider::getId).toList();
        Map<UUID, Long> pendingCounts = new HashMap<>();
        for (Object[] row : offerRepository.countActivePendingOffersByRider(eligibleIds, now)) {
            pendingCounts.put((UUID) row[0], (Long) row[1]);
        }

        // Batch-load active orders for busy riders (avoids N+1 queries)
        List<UUID> busyRiderIds = eligible.stream()
                .filter(r -> r.getActiveOrderCount() > 0)
                .map(Rider::getId)
                .toList();
        Map<UUID, List<Order>> activeOrdersByRider = new HashMap<>();
        if (!busyRiderIds.isEmpty()) {
            for (Order active : orderRepository.findActiveOrdersForRiders(busyRiderIds)) {
                activeOrdersByRider
                        .computeIfAbsent(active.getAssignedRiderId(), k -> new java.util.ArrayList<>())
                        .add(active);
            }
        }

        double batchRadius = properties.getDispatch().getBatchRadiusKm();
        long pendingDemand = orderRepository.countPendingDemand();
        boolean highSurge = pendingDemand >= Math.max(10, eligible.size());

        CandidateSelection best = eligible.stream()
                .map(rider -> {
                    double dist = distanceByRider.getOrDefault(rider.getId(), Double.MAX_VALUE);
                    long pending = pendingCounts.getOrDefault(rider.getId(), 0L);
                    boolean batched = false;
                    double score = dist + (pending * 1.5); // spread load under concurrent waves

                    if (rider.getActiveOrderCount() > 0) {
                        List<Order> activeOrders = activeOrdersByRider.getOrDefault(rider.getId(), List.of());
                        boolean nearSameRoute = activeOrders.stream().anyMatch(active -> {
                            double dropDist = GeoUtils.distanceKm(
                                    active.getDeliveryLat(), active.getDeliveryLng(),
                                    order.getDeliveryLat(), order.getDeliveryLng());
                            return dropDist <= batchRadius;
                        });
                        if (nearSameRoute) {
                            batched = true;
                            score -= highSurge ? 1.2 : 0.4; // prefer batching during surge
                        } else {
                            score += 2.0; // avoid unrelated detour when idle riders exist
                        }
                    }
                    return new CandidateSelection(rider, dist, batched, score);
                })
                // Deterministic tie-breaker: rider UUID ascending when scores are equal
                .min(Comparator.comparingDouble((CandidateSelection c) -> c.score)
                        .thenComparing(c -> c.rider.getId()))
                .orElse(null);

        return new SelectionOutcome(best, best == null ? "NO_ELIGIBLE_RIDER" : null);
    }

    private void recordDispatchFailure(Order order, String reason) {
        order.setDispatchFailureReason(reason);
        order.setDispatchAttempts(order.getDispatchAttempts() + 1);
    }

    private void dispatchOrderAsyncTrigger(UUID orderId) {
        eventPublisher.publishEvent(new OfferExpiredRedispatchEvent(orderId));
    }

    public record OfferRejectedEvent(UUID orderId) {
    }

    public record OfferExpiredRedispatchEvent(UUID orderId) {
    }

    private record CandidateSelection(Rider rider, double distanceKm, boolean batched, double score) {
    }

    private record SelectionOutcome(CandidateSelection selection, String failureReason) {
    }

    private record AcceptOutcome(OfferDtos.AcceptOfferResponse response, ApiException error, boolean shouldRedispatch) {
        static AcceptOutcome success(OfferDtos.AcceptOfferResponse response) {
            return new AcceptOutcome(response, null, false);
        }

        static AcceptOutcome error(ApiException ex, boolean shouldRedispatch) {
            return new AcceptOutcome(null, ex, shouldRedispatch);
        }
    }
}
