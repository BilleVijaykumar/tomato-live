package com.tomato.live;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationDtos;
import com.tomato.live.location.LocationStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@TestConfiguration
public class TestLocationStoreConfig {

    @Bean
    @Primary
    public InMemoryLocationStore inMemoryLocationStore(AppProperties properties) {
        return new InMemoryLocationStore(properties);
    }

    public static class InMemoryLocationStore implements LocationStore {
        private final AppProperties properties;
        private final ConcurrentHashMap<UUID, LocationDtos.RiderCoordinate> store = new ConcurrentHashMap<>();

        public InMemoryLocationStore(AppProperties properties) {
            this.properties = properties;
        }

        public void clear() {
            store.clear();
        }

        @Override
        public void updateLocation(UUID riderId, double lat, double lng, Instant timestamp) {
            store.put(riderId, new LocationDtos.RiderCoordinate(riderId, lat, lng, timestamp));
        }

        @Override
        public List<LocationDtos.NearbyRider> findNearbyOnlineRiders(double lat, double lng,
                                                                     double radiusKm, int limit, Instant now) {
            Instant cutoff = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
            return store.values().stream()
                    .filter(c -> c.lastSeenAt().isAfter(cutoff))
                    .map(c -> new LocationDtos.NearbyRider(
                            c.riderId(),
                            c.lat(),
                            c.lng(),
                            GeoUtils.distanceKm(lat, lng, c.lat(), c.lng()),
                            c.lastSeenAt()))
                    .filter(nr -> nr.distanceKm() <= radiusKm)
                    .sorted(Comparator.comparingDouble(LocationDtos.NearbyRider::distanceKm))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<LocationDtos.RiderCoordinate> getRiderLocation(UUID riderId, Instant now) {
            Instant cutoff = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
            LocationDtos.RiderCoordinate coord = store.get(riderId);
            if (coord == null || !coord.lastSeenAt().isAfter(cutoff)) {
                return Optional.empty();
            }
            return Optional.of(coord);
        }

        @Override
        public void removeRider(UUID riderId) {
            store.remove(riderId);
        }

        @Override
        public List<UUID> removeStaleRiders(Instant cutoff) {
            List<UUID> removed = new ArrayList<>();
            store.entrySet().removeIf(entry -> {
                if (!entry.getValue().lastSeenAt().isAfter(cutoff)) {
                    removed.add(entry.getKey());
                    return true;
                }
                return false;
            });
            return removed;
        }

        @Override
        public long countOnlineRiders(Instant now) {
            Instant cutoff = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
            return store.values().stream().filter(c -> c.lastSeenAt().isAfter(cutoff)).count();
        }
    }
}
