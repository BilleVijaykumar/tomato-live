package com.tomato.live.restaurant;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class RestaurantDtos {

    private RestaurantDtos() {
    }

    public record CreateRestaurantRequest(
            @NotBlank @Size(max = 160) String name,
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng,
            @Size(max = 255) String address,
            @Min(1) @Max(120) Integer avgPrepMinutes
    ) {
    }

    public record RestaurantResponse(
            UUID id,
            UUID ownerUserId,
            String name,
            double lat,
            double lng,
            String address,
            int avgPrepMinutes,
            boolean open
    ) {
        public static RestaurantResponse from(Restaurant r) {
            return new RestaurantResponse(
                    r.getId(),
                    r.getOwnerUserId(),
                    r.getName(),
                    r.getLat(),
                    r.getLng(),
                    r.getAddress(),
                    r.getAvgPrepMinutes(),
                    r.isOpen()
            );
        }
    }
}
