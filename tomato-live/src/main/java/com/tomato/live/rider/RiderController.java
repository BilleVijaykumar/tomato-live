package com.tomato.live.rider;

import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
@Tag(name = "Riders", description = "Rider profile, availability, and capacity management")
public class RiderController {

    private final RiderService riderService;

    @GetMapping("/{id}")
    @Operation(summary = "Get rider details")
    public RiderDtos.RiderResponse getById(@PathVariable UUID id,
                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return riderService.getById(id, user);
    }

    @PatchMapping("/{id}/availability")
    @Operation(summary = "Toggle rider availability")
    public RiderDtos.RiderResponse updateAvailability(
            @PathVariable UUID id,
            @Valid @RequestBody RiderDtos.UpdateAvailabilityRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return riderService.updateAvailability(id, request.available(), user);
    }

    @PatchMapping("/{id}/capacity")
    @Operation(summary = "Update rider carrying capacity (ADMIN)")
    public RiderDtos.RiderResponse updateCapacity(
            @PathVariable UUID id,
            @Valid @RequestBody RiderDtos.UpdateCapacityRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return riderService.updateCapacity(id, request.capacity(), user);
    }
}
