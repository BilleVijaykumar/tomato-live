package com.tomato.live.location;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderService;
import com.tomato.live.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class RiderLocationService {

    private static final double DUPLICATE_COORD_EPSILON = 1e-6;
    private static final long MAX_FUTURE_SKEW_SECONDS = 60;

    private final LocationStore locationStore;
    private final RiderRepository riderRepository;
    private final RiderService riderService;
    private final JdbcTemplate jdbcTemplate;
    private final AppProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    public LocationDtos.LocationUpdateResponse updateLocation(UUID riderId,
                                                              LocationDtos.LocationUpdateRequest request,
                                                              AuthenticatedUser user) {
        riderService.verifyRiderAccess(riderId, user);
        GeoUtils.validateCoordinates(request.lat(), request.lng());

        if (!riderRepository.existsById(riderId)) {
            throw ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + riderId);
        }

        Instant now = Instant.now();
        Instant effectiveTs = request.timestamp() != null ? request.timestamp() : now;
        if (effectiveTs.isAfter(now.plusSeconds(MAX_FUTURE_SKEW_SECONDS))) {
            throw ApiException.badRequest("FUTURE_LOCATION_TIMESTAMP",
                    "Location timestamp cannot be more than " + MAX_FUTURE_SKEW_SECONDS + " seconds in the future");
        }

        // Check existing latest location for out-of-order rejection, duplicate suppression, and jump detection
        Optional<LocationDtos.RiderCoordinate> existingOpt = locationStore.getRiderLocation(riderId, now);
        boolean suspiciousJump = false;
        String note = null;

        if (existingOpt.isPresent()) {
            LocationDtos.RiderCoordinate existing = existingOpt.get();

            if (effectiveTs.isBefore(existing.lastSeenAt())) {
                throw ApiException.conflict("OUT_OF_ORDER_LOCATION",
                        "Incoming location timestamp (" + effectiveTs + ") is older than latest recorded ("
                                + existing.lastSeenAt() + ")");
            }

            boolean sameCoords = Math.abs(existing.lat() - request.lat()) < DUPLICATE_COORD_EPSILON
                    && Math.abs(existing.lng() - request.lng()) < DUPLICATE_COORD_EPSILON;
            if (sameCoords && effectiveTs.equals(existing.lastSeenAt())) {
                return new LocationDtos.LocationUpdateResponse(
                        riderId, existing.lat(), existing.lng(), true, existing.lastSeenAt(),
                        true, false, "Duplicate GPS update ignored idempotently");
            }

            double jumpedKm = GeoUtils.distanceKm(existing.lat(), existing.lng(), request.lat(), request.lng());
            double impliedSpeed = GeoUtils.impliedSpeedKmh(
                    existing.lat(), existing.lng(), existing.lastSeenAt(),
                    request.lat(), request.lng(), effectiveTs);
            if (jumpedKm >= properties.getLocation().getMinJumpCheckDistanceKm()
                    && impliedSpeed > properties.getLocation().getMaxRealisticSpeedKmh()) {
                suspiciousJump = true;
                note = "Flagged suspicious GPS jump (" + GeoUtils.round(jumpedKm, 2) + " km, implied "
                        + GeoUtils.round(impliedSpeed, 1) + " km/h)";
                log.warn("Suspicious GPS jump for riderId={}: {}", riderId, note);
            }
        }

        // 1. Hot-path O(log N) Redis GEO + freshness ZSET write
        locationStore.updateLocation(riderId, request.lat(), request.lng(), effectiveTs);

        // 2. Conditional non-version-bumping DB sync:
        //    - Never overwrites a newer timestamp under concurrent requests
        //    - Never contends with JPA @Version dispatch/acceptance locks on riders row
        Timestamp ts = Timestamp.from(effectiveTs);
        jdbcTemplate.update(
                "UPDATE riders SET last_lat = ?, last_lng = ?, last_seen_at = ?, online = true "
                        + "WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at <= ?)",
                request.lat(), request.lng(), ts, riderId, ts
        );

        // 3. Publish in-process event to push real-time SSE location + dynamic ETA updates
        eventPublisher.publishEvent(new LocationDtos.RiderLocationUpdatedEvent(
                riderId, request.lat(), request.lng(), request.speedKmh(), effectiveTs));

        return new LocationDtos.LocationUpdateResponse(
                riderId, request.lat(), request.lng(), true, effectiveTs, false, suspiciousJump, note);
    }

    public Optional<LocationDtos.RiderCoordinate> getRiderLocation(UUID riderId) {
        return locationStore.getRiderLocation(riderId, Instant.now());
    }

    public void markOffline(UUID riderId, AuthenticatedUser user) {
        riderService.verifyRiderAccess(riderId, user);
        if (!riderRepository.existsById(riderId)) {
            throw ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + riderId);
        }
        locationStore.removeRider(riderId);
        jdbcTemplate.update("UPDATE riders SET online = false WHERE id = ?", riderId);
        log.info("Rider {} explicitly went offline; removed from location store", riderId);
    }
}
