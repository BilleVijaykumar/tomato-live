package com.tomato.live.location;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class LocationDtos {

    private LocationDtos() {
    }

    public record LocationUpdateRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
            @JsonAlias("speed_kmh") Double speedKmh,
            Double heading,
            @JsonAlias({"updated_at", "recorded_at"}) Instant timestamp
    ) {
        public LocationUpdateRequest(Double lat, Double lng, Double speedKmh, Double heading) {
            this(lat, lng, speedKmh, heading, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LocationUpdateResponse(
            UUID riderId,
            double lat,
            double lng,
            boolean online,
            Instant recordedAt,
            boolean duplicate,
            boolean suspiciousJump,
            String note
    ) {
    }

    public record RiderCoordinate(
            UUID riderId,
            double lat,
            double lng,
            Instant lastSeenAt
    ) {
    }

    public record NearbyRider(
            UUID riderId,
            double lat,
            double lng,
            double distanceKm,
            Instant lastSeenAt
    ) {
    }

    public record RiderLocationUpdatedEvent(
            UUID riderId,
            double lat,
            double lng,
            Double speedKmh,
            Instant recordedAt
    ) {
    }
}
