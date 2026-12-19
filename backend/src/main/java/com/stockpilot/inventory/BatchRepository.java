package com.stockpilot.inventory;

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
}
