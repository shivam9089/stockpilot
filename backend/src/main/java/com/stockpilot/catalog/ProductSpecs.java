package com.stockpilot.catalog;

import jakarta.persistence.criteria.Subquery;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/** Composable filters for the product list (JPA Criteria, so no string-built queries). */
final class ProductSpecs {

    private ProductSpecs() {}

    static Specification<Product> active(Boolean active) {
        return (root, q, cb) -> active == null ? null : cb.equal(root.get("active"), active);
    }

    static Specification<Product> category(Long categoryId) {
        return (root, q, cb) -> categoryId == null ? null : cb.equal(root.get("category").get("id"), categoryId);
    }

    static Specification<Product> supplier(Long supplierId) {
        return (root, q, cb) -> supplierId == null ? null : cb.equal(root.get("supplier").get("id"), supplierId);
    }

    /** Name or brand contains the text, or a variant's SKU/barcode matches it exactly. */
    static Specification<Product> search(String text) {
        return (root, query, cb) -> {
            if (text == null || text.isBlank()) return null;
            String term = text.trim().toLowerCase(Locale.ROOT);
            String like = "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            Subquery<Long> variantMatch = query.subquery(Long.class);
            var v = variantMatch.from(ProductVariant.class);
            variantMatch.select(v.get("id")).where(
                    cb.equal(v.get("product"), root),
                    cb.or(cb.equal(cb.lower(v.get("sku")), term), cb.equal(v.get("barcode"), text.trim())));
            return cb.or(
                    cb.like(cb.lower(root.get("name")), like, '\\'),
                    cb.like(cb.lower(root.get("brand")), like, '\\'),
                    cb.exists(variantMatch));
        };
    }
}
