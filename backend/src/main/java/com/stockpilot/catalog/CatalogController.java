package com.stockpilot.catalog;

import com.stockpilot.catalog.CatalogDtos.CategoryRequest;
import com.stockpilot.catalog.CatalogDtos.CategoryResponse;
import com.stockpilot.catalog.CatalogDtos.CreateProductRequest;
import com.stockpilot.catalog.CatalogDtos.CreateSupplierRequest;
import com.stockpilot.catalog.CatalogDtos.HistoryEntry;
import com.stockpilot.catalog.CatalogDtos.ProductDetail;
import com.stockpilot.catalog.CatalogDtos.ProductListItem;
import com.stockpilot.catalog.CatalogDtos.SupplierResponse;
import com.stockpilot.catalog.CatalogDtos.UpdateProductRequest;
import com.stockpilot.catalog.CatalogDtos.UpdateSupplierRequest;
import com.stockpilot.catalog.CatalogDtos.UpdateVariantRequest;
import com.stockpilot.catalog.CatalogDtos.VariantLookup;
import com.stockpilot.catalog.CatalogDtos.VariantRequest;
import com.stockpilot.catalog.CatalogDtos.VariantResponse;
import com.stockpilot.catalog.ProductService.ProductFilter;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Catalog is shared by all stores of an org. Everyone can read it; owners and managers edit it. */
@RestController
@RequestMapping("/api/v1")
@Validated
public class CatalogController {

    private static final String EDITORS = "hasAnyRole('OWNER','MANAGER')";
    private static final Map<String, String> PRODUCT_SORTS =
            Map.of("name", "name", "brand", "brand", "createdAt", "createdAt", "updatedAt", "updatedAt");

    private final ProductService products;
    private final ProductHistoryService history;
    private final CategoryService categories;
    private final SupplierService suppliers;

    public CatalogController(ProductService products, ProductHistoryService history, CategoryService categories,
            SupplierService suppliers) {
        this.products = products;
        this.history = history;
        this.categories = categories;
        this.suppliers = suppliers;
    }

    // ---------- products ----------
    @GetMapping("/products")
    public PageResponse<ProductListItem> listProducts(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        return products.list(new ProductFilter(q, categoryId, supplierId, active),
                Paging.of(page, size, sort, PRODUCT_SORTS, Sort.by("name").and(Sort.by("id"))));
    }

    @GetMapping("/products/{id}")
    public ProductDetail getProduct(@PathVariable long id) {
        return products.get(id);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDITORS)
    public ProductDetail createProduct(@Valid @RequestBody CreateProductRequest req) {
        return products.create(req);
    }

    @PatchMapping("/products/{id}")
    @PreAuthorize(EDITORS)
    public ProductDetail updateProduct(@PathVariable long id, @Valid @RequestBody UpdateProductRequest req) {
        return products.update(id, req);
    }

    @GetMapping("/products/{id}/history")
    @PreAuthorize(EDITORS)
    public List<HistoryEntry> productHistory(@PathVariable long id) {
        return history.history(id);
    }

    @PostMapping("/products/{id}/variants")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDITORS)
    public VariantResponse addVariant(@PathVariable long id, @Valid @RequestBody VariantRequest req) {
        return products.addVariant(id, req);
    }

    @PatchMapping("/variants/{id}")
    @PreAuthorize(EDITORS)
    public VariantResponse updateVariant(@PathVariable long id, @Valid @RequestBody UpdateVariantRequest req) {
        return products.updateVariant(id, req);
    }

    /** Scanner / POS: exact SKU or barcode. */
    @GetMapping("/variants/lookup")
    public List<VariantLookup> lookup(@RequestParam @NotBlank String code, @RequestParam(required = false) Long storeId) {
        return products.lookup(code, storeId);
    }

    // ---------- categories ----------
    @GetMapping("/categories")
    public List<CategoryResponse> listCategories() {
        return categories.list();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDITORS)
    public CategoryResponse createCategory(@Valid @RequestBody CategoryRequest req) {
        return categories.create(req);
    }

    @PatchMapping("/categories/{id}")
    @PreAuthorize(EDITORS)
    public CategoryResponse updateCategory(@PathVariable long id, @Valid @RequestBody CategoryRequest req) {
        return categories.update(id, req);
    }

    // ---------- suppliers ----------
    @GetMapping("/suppliers")
    @PreAuthorize(EDITORS)
    public List<SupplierResponse> listSuppliers() {
        return suppliers.list();
    }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDITORS)
    public SupplierResponse createSupplier(@Valid @RequestBody CreateSupplierRequest req) {
        return suppliers.create(req);
    }

    @PatchMapping("/suppliers/{id}")
    @PreAuthorize(EDITORS)
    public SupplierResponse updateSupplier(@PathVariable long id, @Valid @RequestBody UpdateSupplierRequest req) {
        return suppliers.update(id, req);
    }
}
