package com.tomato.live.restaurant;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.user.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RestaurantService {

    private final RestaurantRepository restaurantRepository;

    @Transactional
    public RestaurantDtos.RestaurantResponse create(RestaurantDtos.CreateRestaurantRequest request,
                                                    AuthenticatedUser user) {
        if (!user.isAdmin() && !user.hasRole(Role.RESTAURANT)) {
            throw ApiException.forbidden("FORBIDDEN", "Only RESTAURANT or ADMIN users can create restaurants");
        }
        GeoUtils.validateCoordinates(request.lat(), request.lng());
        Restaurant restaurant = Restaurant.builder()
                .ownerUserId(user.userId())
                .name(request.name().trim())
                .lat(request.lat())
                .lng(request.lng())
                .address(request.address())
                .avgPrepMinutes(request.avgPrepMinutes() != null ? request.avgPrepMinutes() : 15)
                .open(true)
                .build();
        return RestaurantDtos.RestaurantResponse.from(restaurantRepository.save(restaurant));
    }

    @Transactional(readOnly = true)
    public List<RestaurantDtos.RestaurantResponse> listAll() {
        return restaurantRepository.findAll().stream()
                .map(RestaurantDtos.RestaurantResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public Restaurant getEntity(UUID id) {
        return restaurantRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("RESTAURANT_NOT_FOUND", "Restaurant not found: " + id));
    }

    @Transactional(readOnly = true)
    public RestaurantDtos.RestaurantResponse getById(UUID id) {
        return RestaurantDtos.RestaurantResponse.from(getEntity(id));
    }
}
