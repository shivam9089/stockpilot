package com.stockpilot.jobs.imports;

import com.stockpilot.catalog.Category;
import com.stockpilot.catalog.CategoryRepository;
import com.stockpilot.catalog.Product;
import com.stockpilot.catalog.ProductRepository;
import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.stereotype.Component;

/**
 * Writes a chunk of rows in one transaction (the step's), as the importing organization. A row
 * joins an existing product with the same name and brand, or creates it; categories are created
 * on first use. A SKU or barcode that already exists fails just that row: the step retries the
 * chunk one row at a time to find it, skips it, and the error report says why.
 */
@Component
public class ImportWriter implements ItemWriter<ImportRow> {

    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final CategoryRepository categories;

    public ImportWriter(ProductRepository products, ProductVariantRepository variants, CategoryRepository categories) {
        this.products = products;
        this.variants = variants;
        this.categories = categories;
    }

    @Override
    public void write(Chunk<? extends ImportRow> chunk) {
        List<? extends ImportRow> rows = chunk.getItems();
        Set<String> existingSkus = new HashSet<>(variants.findExistingSkus(
                rows.stream().map(r -> r.sku().toLowerCase(Locale.ROOT)).toList()).stream()
                .map(s -> s.toLowerCase(Locale.ROOT)).toList());
        List<String> barcodes = rows.stream().map(ImportRow::barcode).filter(b -> b != null).toList();
        Set<String> existingBarcodes = new HashSet<>(barcodes.isEmpty() ? List.of() : variants.findExistingBarcodes(barcodes));
        Set<String> seenSkus = new HashSet<>(), seenBarcodes = new HashSet<>();
        for (ImportRow r : rows) {
            String sku = r.sku().toLowerCase(Locale.ROOT);
            if (existingSkus.contains(sku) || !seenSkus.add(sku)) {
                throw new ImportRowException(r.lineNo(), r.sku(), "SKU " + r.sku() + " already exists");
            }
            if (r.barcode() != null && (existingBarcodes.contains(r.barcode()) || !seenBarcodes.add(r.barcode()))) {
                throw new ImportRowException(r.lineNo(), r.sku(), "Barcode " + r.barcode() + " already exists");
            }
            Product product = (r.brand() == null ? products.findByNameIgnoreCaseAndBrandIsNull(r.product())
                    : products.findByNameIgnoreCaseAndBrandIgnoreCase(r.product(), r.brand())).stream().findFirst()
                    .orElseGet(() -> newProduct(r));
            ProductVariant v = new ProductVariant(r.sku(), r.variant(), r.mrp(), r.sellPrice(), r.costPrice());
            v.setBarcode(r.barcode());
            v.setReorderLevel(r.reorderLevel());
            v.setReorderQty(r.reorderQty());
            product.addVariant(v);
            products.save(product);
        }
        products.flush(); // surface constraint errors inside this chunk, not at commit
    }

    private Product newProduct(ImportRow r) {
        Product p = new Product(r.product(), r.gstRate());
        p.setBrand(r.brand());
        p.setHsnCode(r.hsn());
        p.setUnit(r.unit());
        p.setTracksExpiry(r.tracksExpiry());
        if (r.category() != null) {
            p.setCategory(categories.findByNameIgnoreCase(r.category())
                    .orElseGet(() -> categories.saveAndFlush(new Category(r.category(), null))));
        }
        return products.save(p);
    }
}
