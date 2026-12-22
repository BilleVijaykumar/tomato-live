package com.tomato.live.rider;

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
import java.util.UUID;

public interface RiderRepository extends JpaRepository<Rider, UUID> {

    Optional<Rider> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT r FROM Rider r WHERE r.id IN :ids AND r.available = true AND r.online = true AND r.activeOrderCount < r.capacity")
    List<Rider> findEligibleByIds(@Param("ids") Collection<UUID> ids);

    @Modifying
    @Query("UPDATE Rider r SET r.online = false WHERE r.online = true AND r.lastSeenAt < :cutoff")
    int markStaleRidersOffline(@Param("cutoff") Instant cutoff);

    long countByOnlineTrue();
}
