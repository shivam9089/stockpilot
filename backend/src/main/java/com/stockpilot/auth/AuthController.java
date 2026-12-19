package com.stockpilot.auth;

import com.stockpilot.auth.AuthDtos.AcceptInviteRequest;
import com.stockpilot.auth.AuthDtos.AuthResponse;
import com.stockpilot.auth.AuthDtos.ForgotPasswordRequest;
import com.stockpilot.auth.AuthDtos.InvitePreviewRequest;
import com.stockpilot.auth.AuthDtos.LoginRequest;
import com.stockpilot.auth.AuthDtos.MeResponse;
import com.stockpilot.auth.AuthDtos.RegisterRequest;
import com.stockpilot.auth.AuthDtos.ResetPasswordRequest;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.invite.InviteDtos.InvitePreview;
import com.stockpilot.invite.InviteService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService auth;
    private final InviteService invites;
    private final AuthCookies cookies;

    public AuthController(AuthService auth, InviteService invites, AuthCookies cookies) {
        this.auth = auth;
        this.invites = invites;
        this.cookies = cookies;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        return withCookie(HttpStatus.CREATED, auth.register(req, ua));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        return withCookie(HttpStatus.OK, auth.login(req, http.getRemoteAddr(), ua));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = AuthCookies.REFRESH, required = false) String refresh,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        try {
            return withCookie(HttpStatus.OK, auth.refresh(refresh, ua));
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.UNAUTHORIZED) {
                // Dead cookie: clear it so the browser stops sending it. Re-thrown for the error body.
                throw new ApiException(e.getStatus(), e.getCode(), e.getMessage(),
                        Map.of(HttpHeaders.SET_COOKIE, cookies.clear()));
            }
            throw e;
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = AuthCookies.REFRESH, required = false) String refresh) {
        auth.logout(refresh);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear()).build();
    }

    @GetMapping("/me")
    public MeResponse me() {
        return auth.me();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgot(@Valid @RequestBody ForgotPasswordRequest req, HttpServletRequest http) {
        auth.forgotPassword(req.email(), http.getRemoteAddr());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> reset(@Valid @RequestBody ResetPasswordRequest req) {
        auth.resetPassword(req.token(), req.password());
        return ResponseEntity.noContent().build();
    }

    /** Invite tokens travel in the body (not the URL) so they don't end up in access logs. */
    @PostMapping("/invites/preview")
    public InvitePreview previewInvite(@Valid @RequestBody InvitePreviewRequest req) {
        return invites.preview(req.token());
    }

    @PostMapping("/invites/accept")
    public ResponseEntity<AuthResponse> acceptInvite(@Valid @RequestBody AcceptInviteRequest req,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        return withCookie(HttpStatus.CREATED, invites.accept(req, ua));
    }

    private ResponseEntity<AuthResponse> withCookie(HttpStatus status, AuthService.Session s) {
        return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE, cookies.refresh(s.refreshToken())).body(s.body());
    }
}
