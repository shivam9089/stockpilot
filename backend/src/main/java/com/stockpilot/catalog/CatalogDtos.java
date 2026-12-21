package com.stockpilot.catalog;

import com.stockpilot.common.web.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class CatalogDtos {

    private CatalogDtos() {}

    static final String SKU = "^[A-Za-z0-9._-]{2,40}$";
    static final String GSTIN = "^[0-9A-Z]{15}$";

    // ---------- references ----------
    public record CategoryRef(long id, String name) {}

    public record SupplierRef(long id, String name) {}

    // ---------- categories ----------
    public record CategoryResponse(long id, String name, @Nullable Long parentId, long productCount) {}

    public record CategoryRequest(@NotBlank @Size(max = 80) String name, Long parentId) {}

    // ---------- suppliers ----------
    public record SupplierResponse(long id, String name, @Nullable String gstin, @Nullable String phone,
            @Nullable String email, @Nullable String address,
            int leadTimeDays, boolean active) {}

    public record CreateSupplierRequest(
            @NotBlank @Size(max = 120) String name,
            @Pattern(regexp = GSTIN, message = "must be a 15-character GSTIN") String gstin,
            @Size(max = 20) String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 500) String address,
            @Min(0) @Max(365) Integer leadTimeDays) {}

    public record UpdateSupplierRequest(
            @Size(min = 1, max = 120) String name,
            @Pattern(regexp = GSTIN, message = "must be a 15-character GSTIN") String gstin,
            @Size(max = 20) String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 500) String address,
            @Min(0) @Max(365) Integer leadTimeDays,
            Boolean active) {}

    // ---------- variants ----------
    public record VariantResponse(long id, String sku, @Nullable String barcode, String name, BigDecimal mrp, BigDecimal sellPrice,
            BigDecimal costPrice, int reorderLevel, int reorderQty, boolean active, long version) {}

    public record VariantRequest(
            @NotBlank @Pattern(regexp = SKU, message = "2-40 letters, digits, dot, dash or underscore") String sku,
            @Pattern(regexp = "^[0-9A-Za-z-]{4,32}$", message = "4-32 letters/digits") String barcode,
            @NotBlank @Size(max = 120) String name,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal mrp,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal sellPrice,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal costPrice,
            @Min(0) Integer reorderLevel,
            @Min(0) Integer reorderQty) {}

    /** {@code version} is the one the client loaded: a mismatch means someone else saved first. */
    public record UpdateVariantRequest(
            @NotNull Long version,
            @Pattern(regexp = SKU, message = "2-40 letters, digits, dot, dash or underscore") String sku,
            @Pattern(regexp = "^([0-9A-Za-z-]{4,32})?$", message = "4-32 letters/digits, or empty to clear") String barcode,
            @Size(min = 1, max = 120) String name,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal mrp,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal sellPrice,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal costPrice,
            @Min(0) Integer reorderLevel,
            @Min(0) Integer reorderQty,
            Boolean active) {}

    // ---------- products ----------
    public record ProductListItem(long id, String name, @Nullable String brand, @Nullable CategoryRef category,
            boolean active, boolean tracksExpiry, BigDecimal gstRate, int variantCount, @Nullable BigDecimal minPrice,
            @Nullable BigDecimal maxPrice,
            List<String> skus) {}

    public record ProductDetail(long id, String name, @Nullable String brand, @Nullable CategoryRef category,
            @Nullable SupplierRef supplier, @Nullable String hsnCode, BigDecimal gstRate, String unit, boolean tracksExpiry, boolean active, long version,
            Instant createdAt, Instant updatedAt, List<VariantResponse> variants) {}

    public record CreateProductRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 120) String brand,
            Long categoryId,
            Long supplierId,
            @Pattern(regexp = "^[0-9]{4,8}$", message = "4-8 digits") String hsnCode,
            @NotNull @DecimalMin("0") @DecimalMax("40") @Digits(integer = 2, fraction = 2) BigDecimal gstRate,
            @Pattern(regexp = "^[A-Z]{1,10}$", message = "e.g. PCS, KG, L") String unit,
            Boolean tracksExpiry,
            @NotEmpty @Size(max = 20) List<@Valid VariantRequest> variants) {}

    public record UpdateProductRequest(
            @NotNull Long version,
            @Size(min = 1, max = 200) String name,
            @Size(max = 120) String brand,
            Long categoryId,
            Long supplierId,
            Boolean clearCategory,
            Boolean clearSupplier,
            @Pattern(regexp = "^([0-9]{4,8})?$", message = "4-8 digits") String hsnCode,
            @DecimalMin("0") @DecimalMax("40") @Digits(integer = 2, fraction = 2) BigDecimal gstRate,
            @Pattern(regexp = "^[A-Z]{1,10}$", message = "e.g. PCS, KG, L") String unit,
            Boolean tracksExpiry,
            Boolean active) {}

    /** POS / scanner lookup result. {@code available} is for the requested store, if one was given. */
    public record VariantLookup(long variantId, long productId, String sku, @Nullable String barcode, String productName,
            String variantName, BigDecimal mrp, BigDecimal sellPrice, BigDecimal gstRate, boolean active,
            @Nullable Integer available) {}

    // ---------- history ----------
    public record HistoryEntry(long revision, Instant at, @Nullable Long userId, @Nullable String userName, String entity, long entityId,
            String entityLabel, String action, Map<String, List<Object>> changes) {}
}
