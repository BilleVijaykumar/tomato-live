package com.tomato.live.dispatch;

import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders/{id}/offers")
@RequiredArgsConstructor
@Tag(name = "Dispatch Offers", description = "Rider delivery offer polling, acceptance, and rejection")
public class OfferController {

    private final DispatchService dispatchService;

    @GetMapping
    @Operation(summary = "List active pending offers for a rider")
    public ResponseEntity<OfferDtos.RiderOffersResponse> listOffers(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(dispatchService.getPendingOffersForRider(id, user));
    }

    @PostMapping("/{offerId}/accept")
    @Operation(summary = "Atomically accept a delivery offer (race-safe)")
    public ResponseEntity<OfferDtos.AcceptOfferResponse> acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(dispatchService.acceptOffer(id, offerId, user));
    }

    @PostMapping("/{offerId}/reject")
    @Operation(summary = "Reject a pending delivery offer and trigger immediate reassignment")
    public ResponseEntity<Map<String, Object>> rejectOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        dispatchService.rejectOffer(id, offerId, user);
        return ResponseEntity.ok(Map.of(
                "offer_id", offerId,
                "rider_id", id,
                "status", OfferStatus.REJECTED
        ));
    }
}
