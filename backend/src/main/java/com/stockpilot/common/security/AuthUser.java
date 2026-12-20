package com.stockpilot.common.security;

import com.stockpilot.user.Role;

/** The signed-in user, rebuilt from the access token on every request (no DB hit). */
public record AuthUser(long userId, long orgId, Role role) {

    public boolean isOwner() {
        return role == Role.OWNER;
    }

    public boolean isManagerOrOwner() {
        return role == Role.OWNER || role == Role.MANAGER;
    }
}
