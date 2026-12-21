package com.stockpilot.auth;

import com.stockpilot.store.StoreType;
import com.stockpilot.user.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public final class AuthDtos {

    private AuthDtos() {}

    /** bcrypt only uses the first 72 bytes, hence the max. */
    private static final int PW_MIN = 8;
    private static final int PW_MAX = 72;

    public record RegisterRequest(
            @NotBlank @Size(max = 120) String organizationName,
            @NotBlank @Size(max = 120) String storeName,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = PW_MIN, max = PW_MAX) String password) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

    public record ForgotPasswordRequest(@NotBlank @Email String email) {}

    public record ResetPasswordRequest(@NotBlank String token, @NotBlank @Size(min = PW_MIN, max = PW_MAX) String password) {}

    public record InvitePreviewRequest(@NotBlank String token) {}

    public record AcceptInviteRequest(
            @NotBlank String token,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(min = PW_MIN, max = PW_MAX) String password) {}

    public record MeStore(long id, String code, String name, StoreType type) {}

    public record MeOrg(long id, String name, String timezone) {}

    public record MeResponse(long id, String name, String email, Role role, MeOrg organization, List<MeStore> stores) {}

    /** The refresh token never appears in a body: it travels only in the httpOnly cookie. */
    public record AuthResponse(String accessToken, long expiresIn, MeResponse user) {}
}
