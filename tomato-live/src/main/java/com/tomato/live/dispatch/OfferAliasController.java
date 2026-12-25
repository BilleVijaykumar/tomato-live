package com.tomato.live.dispatch;

import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Compatible alias endpoints for POST /api/offers/{offerId}/accept and /reject.
 * Delegates to the exact same atomic, ownership-checked DispatchService methods.
 */
@RestController
@RequestMapping("/api/offers")
@RequiredArgsConstructor
@Tag(name = "Dispatch Offers", description = "Rider delivery offer acceptance and rejection aliases")
public class OfferAliasController {

    private final DispatchService dispatchService;

    @PostMapping("/{offerId}/accept")
    @Operation(summary = "Atomically accept a delivery offer belonging to the authenticated rider")
    public ResponseEntity<OfferDtos.AcceptOfferResponse> accept(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(dispatchService.acceptOffer(user.effectiveActorId(), offerId, user));
    }

    @PostMapping("/{offerId}/reject")
    @Operation(summary = "Reject a pending delivery offer belonging to the authenticated rider")
    public ResponseEntity<Map<String, Object>> reject(
            @PathVariable UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        UUID riderId = user.effectiveActorId();
        dispatchService.rejectOffer(riderId, offerId, user);
        return ResponseEntity.ok(Map.of(
                "offer_id", offerId,
                "rider_id", riderId,
                "status", OfferStatus.REJECTED
        ));
    }
}
