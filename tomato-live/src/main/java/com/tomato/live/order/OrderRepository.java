package com.tomato.live.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    List<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Order> findByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId);

    List<Order> findByAssignedRiderIdOrderByCreatedAtDesc(UUID riderId);

    List<Order> findTop100ByOrderByCreatedAtDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT o FROM Order o WHERE o.status = 'READY' AND o.assignedRiderId IS NULL ORDER BY o.readyAt ASC")
    List<Order> findUnassignedReadyOrders();

    @Query("SELECT o FROM Order o WHERE o.assignedRiderId = :riderId AND o.status IN ('READY', 'PICKED_UP')")
    List<Order> findActiveOrdersForRider(@Param("riderId") UUID riderId);

    @Query("SELECT o FROM Order o WHERE o.assignedRiderId IN :riderIds AND o.status IN ('READY', 'PICKED_UP')")
    List<Order> findActiveOrdersForRiders(@Param("riderIds") Collection<UUID> riderIds);

    long countByStatus(OrderStatus status);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.status IN ('READY', 'ACCEPTED') AND o.assignedRiderId IS NULL")
    long countPendingDemand();
}
