package com.stockpilot.store;

import com.stockpilot.common.web.Nullable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class StoreDtos {

    private StoreDtos() {}

    /** Every active store's name, for picking the other side of a transfer. */
    public record StoreDirectoryEntry(long id, String code, String name, StoreType type) {}

    public record StoreResponse(long id, String code, String name, StoreType type, @Nullable String address,
            @Nullable String gstin,
            boolean active) {
        public static StoreResponse of(Store s) {
            return new StoreResponse(s.getId(), s.getCode(), s.getName(), s.getType(), s.getAddress(), s.getGstin(),
                    s.isActive());
        }
    }

    public record CreateStoreRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9-]{2,20}$", message = "2-20 letters, digits or dashes") String code,
            @NotBlank @Size(max = 120) String name,
            @NotNull StoreType type,
            @Size(max = 500) String address,
            @Pattern(regexp = "^[0-9A-Z]{15}$", message = "must be a 15-character GSTIN") String gstin) {}

    public record UpdateStoreRequest(
            @Size(min = 1, max = 120) String name,
            StoreType type,
            @Size(max = 500) String address,
            @Pattern(regexp = "^[0-9A-Z]{15}$", message = "must be a 15-character GSTIN") String gstin,
            Boolean active) {}
}
