package com.tomato.live.user;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.restaurant.Restaurant;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.Rider;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.security.JwtService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest request) {
        Role role = request.role() != null ? request.role() : Role.CUSTOMER;
        if (role == Role.ADMIN) {
            throw ApiException.forbidden("ADMIN_REGISTRATION_FORBIDDEN",
                    "Cannot self-assign ADMIN role through public registration");
        }

        String normalizedEmail = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw ApiException.conflict("EMAIL_ALREADY_EXISTS", "Email is already registered");
        }

        User user = User.builder()
                .name(request.name().trim())
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.password()))
                .role(role)
                .build();
        user = userRepository.save(user);

        UUID actorId = user.getId();
        if (role == Role.RESTAURANT) {
            double lat = request.lat() != null ? request.lat() : 12.9716;
            double lng = request.lng() != null ? request.lng() : 77.5946;
            GeoUtils.validateCoordinates(lat, lng);
            String rName = request.restaurantName() != null && !request.restaurantName().isBlank()
                    ? request.restaurantName().trim()
                    : user.getName() + "'s Kitchen";
            Restaurant restaurant = Restaurant.builder()
                    .ownerUserId(user.getId())
                    .name(rName)
                    .lat(lat)
                    .lng(lng)
                    .avgPrepMinutes(15)
                    .open(true)
                    .build();
            restaurant = restaurantRepository.save(restaurant);
            actorId = restaurant.getId();
        } else if (role == Role.RIDER) {
            int capacity = request.capacity() != null ? request.capacity() : 2;
            Rider rider = Rider.builder()
                    .userId(user.getId())
                    .name(user.getName())
                    .capacity(capacity)
                    .activeOrderCount(0)
                    .online(false)
                    .available(true)
                    .build();
            rider = riderRepository.save(rider);
            actorId = rider.getId();
        }

        user.setActorId(actorId);
        userRepository.save(user);

        String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole(), actorId);
        log.info("Registered new user id={} role={} actorId={}", user.getId(), user.getRole(), actorId);

        return new AuthDtos.AuthResponse(
                user.getId(),
                actorId,
                user.getName(),
                user.getEmail(),
                user.getRole(),
                token,
                "Bearer",
                jwtService.getExpirationSeconds()
        );
    }

    @Transactional(readOnly = true)
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();
        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }

        UUID actorId = user.getActorId() != null ? user.getActorId() : user.getId();
        String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole(), actorId);
        log.info("User logged in id={} role={}", user.getId(), user.getRole());

        return new AuthDtos.AuthResponse(
                user.getId(),
                actorId,
                user.getName(),
                user.getEmail(),
                user.getRole(),
                token,
                "Bearer",
                jwtService.getExpirationSeconds()
        );
    }

    @Transactional(readOnly = true)
    public AuthDtos.UserProfileResponse getProfile(com.tomato.live.security.AuthenticatedUser authUser) {
        String name = userRepository.findById(authUser.userId())
                .map(User::getName)
                .orElse(null);
        return new AuthDtos.UserProfileResponse(
                authUser.userId(),
                authUser.effectiveActorId(),
                name,
                authUser.email(),
                authUser.role()
        );
    }
}
