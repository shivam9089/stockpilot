package com.stockpilot.auth;

import com.stockpilot.common.security.AppProperties;
import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** httpOnly (no JS access), SameSite=Lax (no cross-site POSTs), scoped to the auth endpoints only. */
@Component
public class AuthCookies {

    public static final String REFRESH = "sp_refresh";
    private static final String PATH = "/api/v1/auth";

    private final boolean secure;
    private final Duration ttl;

    public AuthCookies(AppProperties props) {
        this.secure = props.cookie().secure();
        this.ttl = props.jwt().refreshTtl();
    }

    public String refresh(String raw) {
        return base(raw).maxAge(ttl).build().toString();
    }

    public String clear() {
        return base("").maxAge(0).build().toString();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(REFRESH, value).httpOnly(true).secure(secure).sameSite("Lax").path(PATH);
    }
}
