package com.tomato.live.location;

import com.tomato.live.common.ApiException;
import com.tomato.live.rider.RiderService;
import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
@Tag(name = "Rider Location", description = "High-frequency rider location ingestion and lookup")
public class LocationController {

    private final RiderLocationService locationService;
    private final RiderService riderService;

    @PostMapping("/{id}/location")
    @Operation(summary = "Ingest a rider GPS ping (expected every ~5s; silent >60s goes offline)")
    public ResponseEntity<LocationDtos.LocationUpdateResponse> updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody LocationDtos.LocationUpdateRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(locationService.updateLocation(id, request, user));
    }

    @GetMapping("/{id}/location")
    @Operation(summary = "Get a rider's current online location")
    public ResponseEntity<LocationDtos.RiderCoordinate> getLocation(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        riderService.verifyRiderAccess(id, user);
        LocationDtos.RiderCoordinate coord = locationService.getRiderLocation(id)
                .orElseThrow(() -> ApiException.notFound("RIDER_OFFLINE", "Rider is currently offline or has no location"));
        return ResponseEntity.ok(coord);
    }

    @DeleteMapping("/{id}/location")
    @Operation(summary = "Mark a rider offline immediately and remove from nearby-rider GEO index")
    public ResponseEntity<java.util.Map<String, Object>> goOffline(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        locationService.markOffline(id, user);
        return ResponseEntity.ok(java.util.Map.of("rider_id", id, "online", false));
    }
}
