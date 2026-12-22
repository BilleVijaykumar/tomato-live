package com.tomato.live.rider;

import com.tomato.live.common.ApiException;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.user.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RiderService {

    private final RiderRepository riderRepository;

    @Transactional(readOnly = true)
    public Rider getEntity(UUID id) {
        return riderRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + id));
    }

    @Transactional(readOnly = true)
    public RiderDtos.RiderResponse getById(UUID id, AuthenticatedUser user) {
        verifyRiderAccess(id, user);
        return RiderDtos.RiderResponse.from(getEntity(id));
    }

    @Transactional
    public RiderDtos.RiderResponse updateAvailability(UUID id, boolean available, AuthenticatedUser user) {
        verifyRiderAccess(id, user);
        Rider rider = riderRepository.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + id));
        rider.setAvailable(available);
        return RiderDtos.RiderResponse.from(rider);
    }

    @Transactional
    public RiderDtos.RiderResponse updateCapacity(UUID id, int capacity, AuthenticatedUser user) {
        if (!user.isAdmin()) {
            throw ApiException.forbidden("FORBIDDEN", "Only ADMIN can change rider capacity");
        }
        Rider rider = riderRepository.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("RIDER_NOT_FOUND", "Rider not found: " + id));
        if (capacity < rider.getActiveOrderCount()) {
            throw ApiException.conflict("CAPACITY_BELOW_ACTIVE_LOAD",
                    "Cannot reduce capacity below active order count (" + rider.getActiveOrderCount() + ")");
        }
        rider.setCapacity(capacity);
        return RiderDtos.RiderResponse.from(rider);
    }

    public void verifyRiderAccess(UUID riderId, AuthenticatedUser user) {
        if (user.isAdmin()) {
            return;
        }
        if (!user.hasRole(Role.RIDER) || !riderId.equals(user.effectiveActorId())) {
            throw ApiException.forbidden("FORBIDDEN", "You can only access your own rider profile");
        }
    }
}
