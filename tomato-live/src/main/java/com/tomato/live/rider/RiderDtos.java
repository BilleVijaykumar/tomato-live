package com.tomato.live.rider;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class RiderDtos {

    private RiderDtos() {
    }

    public record UpdateAvailabilityRequest(
            @NotNull Boolean available
    ) {
    }

    public record UpdateCapacityRequest(
            @Min(1) @Max(10) int capacity
    ) {
    }

    public record RiderResponse(
            UUID id,
            String name,
            int capacity,
            int activeOrderCount,
            boolean online,
            boolean available,
            Double lat,
            Double lng,
            Instant lastSeenAt
    ) {
        public static RiderResponse from(Rider r) {
            return new RiderResponse(
                    r.getId(),
                    r.getName(),
                    r.getCapacity(),
                    r.getActiveOrderCount(),
                    r.isOnline(),
                    r.isAvailable(),
                    r.getLastLat(),
                    r.getLastLng(),
                    r.getLastSeenAt()
            );
        }
    }
}
