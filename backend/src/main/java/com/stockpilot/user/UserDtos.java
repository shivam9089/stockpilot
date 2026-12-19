package com.stockpilot.user;

import com.stockpilot.common.web.Nullable;
import com.stockpilot.store.Store;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class UserDtos {

    private UserDtos() {}

    public record StoreRef(long id, String code, String name) {
        public static StoreRef of(Store s) {
            return new StoreRef(s.getId(), s.getCode(), s.getName());
        }
    }

    public record UserResponse(long id, String name, String email, Role role, boolean active,
            @Nullable Instant lastLoginAt,
            List<StoreRef> stores) {
        public static UserResponse of(AppUser u) {
            List<StoreRef> stores = u.getStores().stream()
                    .sorted(Comparator.comparing(Store::getName)).map(StoreRef::of).toList();
            return new UserResponse(u.getId(), u.getName(), u.getEmail(), u.getRole(), u.isActive(),
                    u.getLastLoginAt(), stores);
        }
    }

    public record UpdateUserRequest(
            @Size(min = 1, max = 120) String name,
            Role role,
            Set<Long> storeIds,
            Boolean active) {}
}
