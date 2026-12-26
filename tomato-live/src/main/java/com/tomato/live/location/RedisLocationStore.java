package com.tomato.live.location;

import com.tomato.live.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.Metrics;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Redis GEO backed rider location store.
 * - GEOADD key lng lat member (O(log N))
 * - ZADD last_seen_key epochMillis member (O(log N)) for exact 60s staleness checks
 * - GEOSEARCH radius ASC returning nearest fresh riders only
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RedisLocationStore implements LocationStore {

    private final StringRedisTemplate redisTemplate;
    private final AppProperties properties;

    @Override
    public void updateLocation(UUID riderId, double lat, double lng, Instant timestamp) {
        String geoKey = properties.getLocation().getGeoKey();
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        String member = riderId.toString();

        // Redis GEO expects (longitude, latitude)
        redisTemplate.opsForGeo().add(geoKey, new Point(lng, lat), member);
        redisTemplate.opsForZSet().add(lastSeenKey, member, timestamp.toEpochMilli());
    }

    @Override
    public List<LocationDtos.NearbyRider> findNearbyOnlineRiders(double lat, double lng,
                                                                 double radiusKm, int limit, Instant now) {
        String geoKey = properties.getLocation().getGeoKey();
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        long cutoffMillis = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds()).toEpochMilli();

        Circle searchArea = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(limit);

        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(geoKey, searchArea, args);
        if (results == null || results.getContent().isEmpty()) {
            return Collections.emptyList();
        }

        List<LocationDtos.NearbyRider> freshRiders = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> entry : results.getContent()) {
            String member = entry.getContent().getName();
            Double lastSeenScore = redisTemplate.opsForZSet().score(lastSeenKey, member);
            if (lastSeenScore == null || lastSeenScore.longValue() < cutoffMillis) {
                continue; // Rider has gone stale (> 60s silent)
            }
            try {
                UUID riderId = UUID.fromString(member);
                Point point = entry.getContent().getPoint();
                double distanceKm = entry.getDistance() != null ? entry.getDistance().getValue() : 0.0;
                freshRiders.add(new LocationDtos.NearbyRider(
                        riderId,
                        point != null ? point.getY() : lat,
                        point != null ? point.getX() : lng,
                        distanceKm,
                        Instant.ofEpochMilli(lastSeenScore.longValue())
                ));
            } catch (IllegalArgumentException ignored) {
                log.warn("Ignoring malformed riderId member in Redis GEO: {}", member);
            }
        }
        return freshRiders;
    }

    @Override
    public Optional<LocationDtos.RiderCoordinate> getRiderLocation(UUID riderId, Instant now) {
        String geoKey = properties.getLocation().getGeoKey();
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        String member = riderId.toString();
        long cutoffMillis = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds()).toEpochMilli();

        Double score = redisTemplate.opsForZSet().score(lastSeenKey, member);
        if (score == null || score.longValue() < cutoffMillis) {
            return Optional.empty();
        }
        List<Point> points = redisTemplate.opsForGeo().position(geoKey, member);
        if (points == null || points.isEmpty() || points.get(0) == null) {
            return Optional.empty();
        }
        Point point = points.get(0);
        return Optional.of(new LocationDtos.RiderCoordinate(
                riderId, point.getY(), point.getX(), Instant.ofEpochMilli(score.longValue())));
    }

    @Override
    public void removeRider(UUID riderId) {
        String geoKey = properties.getLocation().getGeoKey();
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        String member = riderId.toString();
        redisTemplate.opsForZSet().remove(lastSeenKey, member);
        redisTemplate.opsForGeo().remove(geoKey, member);
    }

    @Override
    public List<UUID> removeStaleRiders(Instant cutoff) {
        String geoKey = properties.getLocation().getGeoKey();
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        long cutoffMillis = cutoff.toEpochMilli();

        Set<String> stale = redisTemplate.opsForZSet().rangeByScore(lastSeenKey, Double.NEGATIVE_INFINITY, cutoffMillis);
        if (stale == null || stale.isEmpty()) {
            return Collections.emptyList();
        }

        Object[] members = stale.toArray();
        redisTemplate.opsForZSet().remove(lastSeenKey, members);
        redisTemplate.opsForGeo().remove(geoKey, stale.toArray(String[]::new));

        List<UUID> removedIds = new ArrayList<>(stale.size());
        for (String member : stale) {
            try {
                removedIds.add(UUID.fromString(member));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return removedIds;
    }

    @Override
    public long countOnlineRiders(Instant now) {
        String lastSeenKey = properties.getLocation().getLastSeenKey();
        long cutoffMillis = now.minusSeconds(properties.getLocation().getOfflineThresholdSeconds()).toEpochMilli();
        Long count = redisTemplate.opsForZSet().count(lastSeenKey, cutoffMillis, Double.POSITIVE_INFINITY);
        return count != null ? count : 0L;
    }
}
