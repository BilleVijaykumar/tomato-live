package com.tomato.live.support;

import com.tomato.live.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@RequiredArgsConstructor
@Tag(name = "AI Support", description = "Grounded customer support backed by live order, rider, and dispatch tools")
public class SupportController {

    private final SupportService supportService;

    @PostMapping("/ask")
    @Operation(summary = "Ask grounded questions about an order (e.g., where is my order / why is it late)")
    public ResponseEntity<SupportDtos.SupportAskResponse> ask(
            @Valid @RequestBody SupportDtos.SupportAskRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(supportService.ask(request, user));
    }
}
