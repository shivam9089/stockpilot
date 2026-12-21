package com.stockpilot.common.security;

import com.stockpilot.common.error.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class CurrentUser {

    private CurrentUser() {}

    public static AuthUser orNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser user ? user : null;
    }

    public static AuthUser get() {
        AuthUser user = orNull();
        if (user == null) throw ApiException.unauthorized("UNAUTHENTICATED", "Sign in first");
        return user;
    }
}
