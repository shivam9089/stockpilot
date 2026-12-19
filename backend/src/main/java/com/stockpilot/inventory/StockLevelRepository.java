package com.stockpilot.inventory;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StockLevelRepository extends JpaRepository<StockLevel, Long> {

    /**
     * Creates the (store, variant) row if missing, race-free (two first-ever receipts at once).
     * Native SQL is not tenant-filtered, so org_id is passed explicitly.
     */
    @Modifying
    @Query(value = "insert into stock_levels (org_id, store_id, variant_id) values (:orgId, :storeId, :variantId) "
            + "on conflict (store_id, variant_id) do nothing", nativeQuery = true)
    int ensureRow(long orgId, long storeId, long variantId);

    /** SELECT … FOR UPDATE: every stock change for one (store, variant) happens one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from StockLevel l where l.store.id = :storeId and l.variant.id = :variantId")
    Optional<StockLevel> lock(long storeId, long variantId);

    Optional<StockLevel> findByStoreIdAndVariantId(long storeId, long variantId);

    @Query("select l.variant.id, l.onHand - l.reserved from StockLevel l where l.store.id = :storeId and l.variant.id in :variantIds")
    List<Object[]> availableRows(long storeId, Collection<Long> variantIds);

    default Map<Long, Integer> availableByVariant(long storeId, Collection<Long> variantIds) {
        Map<Long, Integer> out = new HashMap<>();
        for (Object[] r : availableRows(storeId, variantIds)) out.put((Long) r[0], (Integer) r[1]);
        return out;
    }
}
