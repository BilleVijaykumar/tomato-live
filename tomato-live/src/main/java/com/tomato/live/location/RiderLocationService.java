package com.tomato.live.location;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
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

    private final LocationStore locationStore;
    private final RiderRepository riderRepository;
    private final RiderService riderService;
    private final JdbcTemplate jdbcTemplate;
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

        // 1. Hot-path O(log N) Redis GEO + freshness ZSET write
        locationStore.updateLocation(riderId, request.lat(), request.lng(), now);

        // 2. Lightweight non-version-bumping DB sync so high-frequency pings never contend
        //    with optimistic/pessimistic dispatch locks on the riders row.
        jdbcTemplate.update(
                "UPDATE riders SET last_lat = ?, last_lng = ?, last_seen_at = ?, online = true WHERE id = ?",
                request.lat(), request.lng(), Timestamp.from(now), riderId
        );

        // 3. Publish in-process event to push real-time SSE location + ETA updates
        eventPublisher.publishEvent(new LocationDtos.RiderLocationUpdatedEvent(
                riderId, request.lat(), request.lng(), request.speedKmh(), now));

        return new LocationDtos.LocationUpdateResponse(riderId, request.lat(), request.lng(), true, now);
    }

    public Optional<LocationDtos.RiderCoordinate> getRiderLocation(UUID riderId) {
        return locationStore.getRiderLocation(riderId, Instant.now());
    }
}
