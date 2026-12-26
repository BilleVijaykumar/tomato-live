package com.tomato.live.location;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LocationStore {

    void updateLocation(UUID riderId, double lat, double lng, Instant timestamp);

    List<LocationDtos.NearbyRider> findNearbyOnlineRiders(double lat, double lng,
                                                          double radiusKm, int limit, Instant now);

    Optional<LocationDtos.RiderCoordinate> getRiderLocation(UUID riderId, Instant now);

    void removeRider(UUID riderId);

    List<UUID> removeStaleRiders(Instant cutoff);

    long countOnlineRiders(Instant now);
}
