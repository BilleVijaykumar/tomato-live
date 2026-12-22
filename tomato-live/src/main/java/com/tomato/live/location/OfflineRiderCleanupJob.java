package com.tomato.live.location;

import com.tomato.live.config.AppProperties;
import com.tomato.live.rider.RiderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Periodically evicts riders who have not sent a location ping within the offline threshold (60s)
 * from Redis GEO and marks them offline in PostgreSQL.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OfflineRiderCleanupJob {

    private final LocationStore locationStore;
    private final RiderRepository riderRepository;
    private final AppProperties properties;

    @Scheduled(fixedDelayString = "${tomato.location.cleanup-interval-ms:15000}")
    @Transactional
    public void markSilentRidersOffline() {
        int threshold = properties.getLocation().getOfflineThresholdSeconds();
        Instant cutoff = Instant.now().minusSeconds(threshold);
        try {
            List<UUID> removed = locationStore.removeStaleRiders(cutoff);
            int dbUpdated = riderRepository.markStaleRidersOffline(cutoff);
            if (!removed.isEmpty() || dbUpdated > 0) {
                log.info("Offline sweep removed {} stale riders from GEO and marked {} offline in DB",
                        removed.size(), dbUpdated);
            }
        } catch (Exception ex) {
            log.warn("Offline rider cleanup failed: {}", ex.getMessage());
        }
    }
}
