package com.tomato.live.restaurant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.tomato.live.security.AuthenticatedUser;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants")
@RequiredArgsConstructor
@Tag(name = "Restaurants", description = "Restaurant registration and lookup")
public class RestaurantController {

    private final RestaurantService restaurantService;

    @PostMapping
    @Operation(summary = "Create a restaurant")
    public ResponseEntity<RestaurantDtos.RestaurantResponse> create(
            @Valid @RequestBody RestaurantDtos.CreateRestaurantRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(restaurantService.create(request, user));
    }

    @GetMapping
    @Operation(summary = "List restaurants")
    public List<RestaurantDtos.RestaurantResponse> list() {
        return restaurantService.listAll();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get restaurant by ID")
    public RestaurantDtos.RestaurantResponse getById(@PathVariable UUID id) {
        return restaurantService.getById(id);
    }
}
