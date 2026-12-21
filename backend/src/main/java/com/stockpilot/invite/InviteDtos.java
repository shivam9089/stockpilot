package com.stockpilot.invite;

import com.stockpilot.user.Role;
import com.stockpilot.user.UserDtos.StoreRef;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class InviteDtos {

    private InviteDtos() {}

    public record CreateInviteRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull Role role,
            @NotEmpty Set<Long> storeIds) {}

    public record InviteResponse(long id, String email, Role role, Instant expiresAt, List<StoreRef> stores) {}

    public record InvitePreview(String organizationName, String email, Role role) {}
}
