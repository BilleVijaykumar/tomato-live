package com.tomato.live.security;

import com.tomato.live.user.Role;

import java.util.UUID;

public record AuthenticatedUser(
        UUID userId,
        String email,
        Role role,
        UUID actorId
) {
    public boolean hasRole(Role target) {
        return this.role == target;
    }

    public boolean isAdmin() {
        return this.role == Role.ADMIN;
    }

    public UUID effectiveActorId() {
        return actorId != null ? actorId : userId;
    }
}
