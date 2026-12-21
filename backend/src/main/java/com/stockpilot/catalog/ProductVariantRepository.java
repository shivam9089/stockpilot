package com.stockpilot.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductVariantRepository extends JpaRepository<ProductVariant, Long> {

    List<ProductVariant> findByProductIdInOrderById(Collection<Long> productIds);

    /**
     * citext gotcha: "citext_column = ?" with a varchar parameter is resolved as text = text,
     * i.e. CASE-SENSITIVE. Compare lower() on both sides instead. Pass lower-cased SKUs.
     */
    @Query("select v.sku from ProductVariant v where lower(v.sku) in :lowerSkus")
    List<String> findExistingSkus(Collection<String> lowerSkus);

    @Query("select v.barcode from ProductVariant v where v.barcode in :barcodes")
    List<String> findExistingBarcodes(Collection<String> barcodes);

    /** Exact SKU (case-insensitive, citext) or barcode match: what a scanner or the POS types in. */
    @Query("select v from ProductVariant v join fetch v.product p where lower(v.sku) = lower(:code) or v.barcode = :code")
    List<ProductVariant> lookup(String code);

    @Query("select v from ProductVariant v join fetch v.product where v.id = :id")
    Optional<ProductVariant> findWithProduct(long id);

    @Query("select v from ProductVariant v join fetch v.product where v.id in :ids")
    List<ProductVariant> findAllWithProduct(Collection<Long> ids);
}
