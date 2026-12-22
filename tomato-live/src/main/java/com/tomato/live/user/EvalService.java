package com.tomato.live.user;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class EvalService {

    private final AppProperties properties;
    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public EvalDtos.EvalActorsResponse createActors(EvalDtos.EvalActorsRequest request) {
        if (!properties.getEval().isEnabled()) {
            throw ApiException.forbidden("EVAL_DISABLED",
                    "Evaluation actor endpoint is disabled. Set EVAL_ENABLED=true to enable it.");
        }

        double baseLat = request.near() != null ? request.near().lat() : 12.9716;
        double baseLng = request.near() != null ? request.near().lng() : 77.5946;
        GeoUtils.validateCoordinates(baseLat, baseLng);

        int riderCapacity = request.riderCapacity() != null ? request.riderCapacity() : 2;
        String batchId = UUID.randomUUID().toString().substring(0, 8);
        String sharedHash = passwordEncoder.encode(UUID.randomUUID().toString());

        List<EvalDtos.EvalRider> riders = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            String email = "eval-rider-" + batchId + "-" + i + "@tomato.local";
            User user = userRepository.save(User.builder()
                    .name("Eval Rider " + (i + 1))
                    .email(email)
                    .passwordHash(sharedHash)
                    .role(Role.RIDER)
                    .build());

            Rider rider = riderRepository.save(Rider.builder()
                    .userId(user.getId())
                    .name(user.getName())
                    .capacity(riderCapacity)
                    .activeOrderCount(0)
                    .online(false)
                    .available(true)
                    .build());

            user.setActorId(rider.getId());
            userRepository.save(user);

            String token = jwtService.generateToken(user.getId(), email, Role.RIDER, rider.getId());
            riders.add(new EvalDtos.EvalRider(rider.getId(), token, rider.getCapacity()));
        }

        List<EvalDtos.EvalActor> restaurants = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            String email = "eval-restaurant-" + batchId + "-" + i + "@tomato.local";
            User user = userRepository.save(User.builder()
                    .name("Eval Restaurant " + (i + 1))
                    .email(email)
                    .passwordHash(sharedHash)
                    .role(Role.RESTAURANT)
                    .build());

            double latOffset = (i % 5) * 0.002;
            double lngOffset = (i / 5) * 0.002;
            Restaurant restaurant = restaurantRepository.save(Restaurant.builder()
                    .ownerUserId(user.getId())
                    .name(user.getName())
                    .lat(baseLat + latOffset)
                    .lng(baseLng + lngOffset)
                    .avgPrepMinutes(12)
                    .open(true)
                    .build());

            user.setActorId(restaurant.getId());
            userRepository.save(user);

            String token = jwtService.generateToken(user.getId(), email, Role.RESTAURANT, restaurant.getId());
            restaurants.add(new EvalDtos.EvalActor(restaurant.getId(), token));
        }

        List<EvalDtos.EvalActor> customers = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            String email = "eval-customer-" + batchId + "-" + i + "@tomato.local";
            User user = userRepository.save(User.builder()
                    .name("Eval Customer " + (i + 1))
                    .email(email)
                    .passwordHash(sharedHash)
                    .role(Role.CUSTOMER)
                    .build());
            user.setActorId(user.getId());
            userRepository.save(user);

            String token = jwtService.generateToken(user.getId(), email, Role.CUSTOMER, user.getId());
            customers.add(new EvalDtos.EvalActor(user.getId(), token));
        }

        log.info("Created eval batch={} riders={} restaurants={} customers={} capacity={}",
                batchId, riders.size(), restaurants.size(), customers.size(), riderCapacity);
        return new EvalDtos.EvalActorsResponse(riders, restaurants, customers);
    }
}
