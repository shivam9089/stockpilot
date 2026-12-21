package com.stockpilot.catalog;

import com.stockpilot.catalog.CatalogDtos.CategoryRef;
import com.stockpilot.catalog.CatalogDtos.CreateProductRequest;
import com.stockpilot.catalog.CatalogDtos.ProductDetail;
import com.stockpilot.catalog.CatalogDtos.ProductListItem;
import com.stockpilot.catalog.CatalogDtos.UpdateProductRequest;
import com.stockpilot.catalog.CatalogDtos.UpdateVariantRequest;
import com.stockpilot.catalog.CatalogDtos.VariantLookup;
import com.stockpilot.catalog.CatalogDtos.VariantRequest;
import com.stockpilot.catalog.CatalogDtos.VariantResponse;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.inventory.StockLevelRepository;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    public record ProductFilter(String q, Long categoryId, Long supplierId, Boolean active) {}

    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final CategoryService categories;
    private final SupplierService suppliers;
    private final StockLevelRepository stockLevels;
    private final StoreAccessService storeAccess;
    private final CatalogMapper mapper;

    public ProductService(ProductRepository products, ProductVariantRepository variants, CategoryService categories,
            SupplierService suppliers, StockLevelRepository stockLevels, StoreAccessService storeAccess,
            CatalogMapper mapper) {
        this.products = products;
        this.variants = variants;
        this.categories = categories;
        this.suppliers = suppliers;
        this.stockLevels = stockLevels;
        this.storeAccess = storeAccess;
        this.mapper = mapper;
    }

    /**
     * Two queries (plus Spring's count) however big the page: products with their category,
     * then all variants of those products in one IN query. No N+1.
     */
    @Transactional(readOnly = true)
    public PageResponse<ProductListItem> list(ProductFilter f, Pageable pageable) {
        Specification<Product> spec = Specification.allOf(ProductSpecs.search(f.q()), ProductSpecs.category(f.categoryId()),
                ProductSpecs.supplier(f.supplierId()), ProductSpecs.active(f.active() == null ? Boolean.TRUE : f.active()));
        Page<Product> page = products.findAll(spec, pageable);
        List<Long> ids = page.map(Product::getId).getContent();
        Map<Long, List<ProductVariant>> byProduct = ids.isEmpty() ? Map.of()
                : variants.findByProductIdInOrderById(ids).stream()
                        .collect(Collectors.groupingBy(v -> v.getProduct().getId()));
        return PageResponse.of(page, p -> listItem(p, byProduct.getOrDefault(p.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public ProductDetail get(long id) {
        return mapper.toDetail(products.findDetail(id).orElseThrow(() -> ApiException.notFound("Product")));
    }

    @Transactional
    public ProductDetail create(CreateProductRequest req) {
        checkUnique(req.variants().stream().map(VariantRequest::sku).toList(),
                req.variants().stream().map(VariantRequest::barcode).filter(Objects::nonNull).toList());
        Product p = new Product(req.name().trim(), req.gstRate());
        p.setBrand(blankToNull(req.brand()));
        if (req.categoryId() != null) p.setCategory(categories.require(req.categoryId()));
        if (req.supplierId() != null) p.setSupplier(suppliers.require(req.supplierId()));
        p.setHsnCode(blankToNull(req.hsnCode()));
        if (req.unit() != null) p.setUnit(req.unit());
        p.setTracksExpiry(Boolean.TRUE.equals(req.tracksExpiry()));
        req.variants().forEach(v -> p.addVariant(newVariant(v)));
        return mapper.toDetail(products.save(p));
    }

    @Transactional
    public ProductDetail update(long id, UpdateProductRequest req) {
        Product p = products.findDetail(id).orElseThrow(() -> ApiException.notFound("Product"));
        requireVersion(p.getVersion(), req.version());
        if (req.name() != null) p.setName(req.name().trim());
        if (req.brand() != null) p.setBrand(blankToNull(req.brand()));
        if (Boolean.TRUE.equals(req.clearCategory())) p.setCategory(null);
        else if (req.categoryId() != null) p.setCategory(categories.require(req.categoryId()));
        if (Boolean.TRUE.equals(req.clearSupplier())) p.setSupplier(null);
        else if (req.supplierId() != null) p.setSupplier(suppliers.require(req.supplierId()));
        if (req.hsnCode() != null) p.setHsnCode(blankToNull(req.hsnCode()));
        if (req.gstRate() != null) p.setGstRate(req.gstRate());
        if (req.unit() != null) p.setUnit(req.unit());
        if (req.tracksExpiry() != null) p.setTracksExpiry(Boolean.TRUE.equals(req.tracksExpiry()));
        if (req.active() != null) p.setActive(req.active());
        products.flush(); // surface version conflicts and constraint errors here, with the right error code
        return mapper.toDetail(p);
    }

    @Transactional
    public VariantResponse addVariant(long productId, VariantRequest req) {
        Product p = products.findById(productId).orElseThrow(() -> ApiException.notFound("Product"));
        checkUnique(List.of(req.sku()), req.barcode() == null ? List.of() : List.of(req.barcode()));
        ProductVariant v = p.addVariant(newVariant(req));
        variants.saveAndFlush(v);
        return mapper.toResponse(v);
    }

    @Transactional
    public VariantResponse updateVariant(long id, UpdateVariantRequest req) {
        ProductVariant v = variants.findById(id).orElseThrow(() -> ApiException.notFound("Variant"));
        requireVersion(v.getVersion(), req.version());
        if (req.sku() != null && !req.sku().equalsIgnoreCase(v.getSku())) {
            checkUnique(List.of(req.sku()), List.of());
            v.setSku(req.sku());
        }
        if (req.barcode() != null) {
            String barcode = blankToNull(req.barcode());
            if (barcode != null && !barcode.equals(v.getBarcode())) checkUnique(List.of(), List.of(barcode));
            v.setBarcode(barcode);
        }
        if (req.name() != null) v.setName(req.name().trim());
        if (req.mrp() != null) v.setMrp(req.mrp());
        if (req.sellPrice() != null) v.setSellPrice(req.sellPrice());
        if (req.costPrice() != null) v.setCostPrice(req.costPrice());
        if (req.reorderLevel() != null) v.setReorderLevel(req.reorderLevel());
        if (req.reorderQty() != null) v.setReorderQty(req.reorderQty());
        if (req.active() != null) v.setActive(req.active());
        checkPrices(v.getMrp(), v.getSellPrice());
        variants.flush();
        return mapper.toResponse(v);
    }

    /** Exact SKU/barcode match. With a store, also says how many are available to sell there. */
    @Transactional(readOnly = true)
    public List<VariantLookup> lookup(String code, Long storeId) {
        if (storeId != null) storeAccess.require(storeId);
        List<ProductVariant> found = variants.lookup(code.trim());
        Map<Long, Integer> available = storeId == null || found.isEmpty() ? Map.of()
                : stockLevels.availableByVariant(storeId, found.stream().map(ProductVariant::getId).toList());
        return found.stream().map(v -> new VariantLookup(v.getId(), v.getProduct().getId(), v.getSku(), v.getBarcode(),
                v.getProduct().getName(), v.getName(), v.getMrp(), v.getSellPrice(), v.getProduct().getGstRate(),
                v.isActive() && v.getProduct().isActive(),
                storeId == null ? null : available.getOrDefault(v.getId(), 0))).toList();
    }

    private ProductListItem listItem(Product p, List<ProductVariant> vs) {
        List<BigDecimal> prices = vs.stream().filter(ProductVariant::isActive).map(ProductVariant::getSellPrice).toList();
        return new ProductListItem(p.getId(), p.getName(), p.getBrand(),
                p.getCategory() == null ? null : new CategoryRef(p.getCategory().getId(), p.getCategory().getName()),
                p.isActive(), p.isTracksExpiry(), p.getGstRate(), vs.size(),
                prices.stream().min(Comparator.naturalOrder()).orElse(null),
                prices.stream().max(Comparator.naturalOrder()).orElse(null),
                vs.stream().map(ProductVariant::getSku).toList());
    }

    private static ProductVariant newVariant(VariantRequest r) {
        checkPrices(r.mrp(), r.sellPrice());
        ProductVariant v = new ProductVariant(r.sku(), r.name().trim(), r.mrp(), r.sellPrice(), r.costPrice());
        v.setBarcode(blankToNull(r.barcode()));
        if (r.reorderLevel() != null) v.setReorderLevel(r.reorderLevel());
        if (r.reorderQty() != null) v.setReorderQty(r.reorderQty());
        return v;
    }

    private static void checkPrices(BigDecimal mrp, BigDecimal sellPrice) {
        if (sellPrice.compareTo(mrp) > 0) {
            throw ApiException.badRequest("PRICE_ABOVE_MRP", "Selling price can't be above MRP");
        }
    }

    private void checkUnique(List<String> skus, List<String> barcodes) {
        Set<String> lower = new java.util.HashSet<>();
        for (String sku : skus) {
            if (!lower.add(sku.toLowerCase(Locale.ROOT))) throw ApiException.conflict("DUPLICATE_SKU", "SKU " + sku + " is listed twice");
        }
        if (barcodes.size() != Set.copyOf(barcodes).size()) throw ApiException.conflict("DUPLICATE_BARCODE", "A barcode is listed twice");
        if (!skus.isEmpty()) {
            List<String> taken = variants.findExistingSkus(skus.stream().map(x -> x.toLowerCase(Locale.ROOT)).toList());
            if (!taken.isEmpty()) throw ApiException.conflict("DUPLICATE_SKU", "SKU already in use: " + String.join(", ", taken));
        }
        if (!barcodes.isEmpty()) {
            List<String> taken = variants.findExistingBarcodes(barcodes);
            if (!taken.isEmpty()) throw ApiException.conflict("DUPLICATE_BARCODE", "Barcode already in use: " + String.join(", ", taken));
        }
    }

    static void requireVersion(long current, long expected) {
        if (current != expected) {
            throw ApiException.conflict("CONCURRENT_UPDATE", "Someone else changed this just now. Reload and try again");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
