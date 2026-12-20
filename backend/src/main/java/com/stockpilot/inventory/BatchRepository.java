package com.stockpilot.inventory;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BatchRepository extends JpaRepository<Batch, Long> {

    Optional<Batch> findByStoreIdAndVariantIdAndBatchNo(long storeId, long variantId, String batchNo);

    /** FEFO order: earliest expiry first, undated batches last, then oldest batch. */
    @Query("select b from Batch b where b.store.id = :storeId and b.variant.id = :variantId and b.qtyOnHand > 0 "
            + "order by b.expiryDate asc nulls last, b.id asc")
    List<Batch> findFefo(long storeId, long variantId);

    /** FEFO for selling: like {@link #findFefo} but never an expired batch. */
    @Query("select b from Batch b where b.store.id = :storeId and b.variant.id = :variantId and b.qtyOnHand > 0 "
            + "and (b.expiryDate is null or b.expiryDate >= :today) order by b.expiryDate asc nulls last, b.id asc")
    List<Batch> findSellable(long storeId, long variantId, LocalDate today);

    /** Units that are on hand but can't be sold because their batch has expired. */
    @Query("select coalesce(sum(b.qtyOnHand), 0) from Batch b where b.store.id = :storeId and b.variant.id = :variantId "
            + "and b.expiryDate < :today")
    long expiredQty(long storeId, long variantId, LocalDate today);
}
