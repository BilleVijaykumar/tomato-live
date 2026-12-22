package com.tomato.live.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface DeliveryOfferRepository extends JpaRepository<DeliveryOffer, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DeliveryOffer d WHERE d.id = :id")
    Optional<DeliveryOffer> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT d FROM DeliveryOffer d WHERE d.riderId = :riderId AND d.status = 'PENDING' AND d.expiresAt > :now ORDER BY d.offeredAt DESC")
    List<DeliveryOffer> findActivePendingOffersForRider(@Param("riderId") UUID riderId, @Param("now") Instant now);

    @Query("SELECT d FROM DeliveryOffer d WHERE d.orderId = :orderId AND d.status = 'PENDING'")
    List<DeliveryOffer> findPendingOffersForOrder(@Param("orderId") UUID orderId);

    @Query("SELECT d.riderId FROM DeliveryOffer d WHERE d.orderId = :orderId AND d.status IN ('REJECTED', 'EXPIRED', 'PENDING', 'ACCEPTED')")
    Set<UUID> findExcludedRiderIdsForOrder(@Param("orderId") UUID orderId);

    @Query("SELECT d FROM DeliveryOffer d WHERE d.status = 'PENDING' AND d.expiresAt <= :now")
    List<DeliveryOffer> findExpiredPendingOffers(@Param("now") Instant now);

    @Query("SELECT d.riderId, COUNT(d) FROM DeliveryOffer d WHERE d.riderId IN :riderIds AND d.status = 'PENDING' AND d.expiresAt > :now GROUP BY d.riderId")
    List<Object[]> countActivePendingOffersByRider(@Param("riderIds") Collection<UUID> riderIds, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE DeliveryOffer d SET d.status = 'CANCELLED', d.respondedAt = :now WHERE d.orderId = :orderId AND d.status = 'PENDING' AND d.id <> :exceptOfferId")
    int cancelOtherPendingOffers(@Param("orderId") UUID orderId, @Param("exceptOfferId") UUID exceptOfferId, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE DeliveryOffer d SET d.status = 'CANCELLED', d.respondedAt = :now WHERE d.orderId = :orderId AND d.status = 'PENDING'")
    int cancelAllPendingOffersForOrder(@Param("orderId") UUID orderId, @Param("now") Instant now);

    boolean existsByOrderIdAndStatusAndExpiresAtAfter(UUID orderId, OfferStatus status, Instant now);
}
