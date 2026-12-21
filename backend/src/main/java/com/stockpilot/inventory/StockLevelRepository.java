package com.stockpilot.inventory;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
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

    /**
     * The "conditional update" reservation: check and increment in one statement, so there is no
     * window between reading the balance and writing it. Postgres takes the row lock, re-checks the
     * WHERE clause against the latest committed row if another transaction got there first, and
     * reports 0 rows when there isn't enough sellable (on hand, unreserved, unexpired) stock.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update stock_levels l
               set reserved = l.reserved + :qty, version = l.version + 1, updated_at = now()
             where l.org_id = :orgId and l.store_id = :storeId and l.variant_id = :variantId
               and l.on_hand - l.reserved - coalesce((select sum(b.qty_on_hand) from batches b
                     where b.store_id = l.store_id and b.variant_id = l.variant_id and b.expiry_date < :today), 0) >= :qty
            """, nativeQuery = true)
    int reserveIfAvailable(long orgId, long storeId, long variantId, int qty, LocalDate today);

    /** Gives held stock back (cancel, reservation expiry). 0 rows means less was reserved than released: a bug. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            update stock_levels set reserved = reserved - :qty, version = version + 1, updated_at = now()
             where org_id = :orgId and store_id = :storeId and variant_id = :variantId and reserved >= :qty
            """, nativeQuery = true)
    int release(long orgId, long storeId, long variantId, int qty);

    @Query("select l.variant.id, l.onHand - l.reserved from StockLevel l where l.store.id = :storeId and l.variant.id in :variantIds")
    List<Object[]> availableRows(long storeId, Collection<Long> variantIds);

    default Map<Long, Integer> availableByVariant(long storeId, Collection<Long> variantIds) {
        Map<Long, Integer> out = new HashMap<>();
        for (Object[] r : availableRows(storeId, variantIds)) out.put((Long) r[0], (Integer) r[1]);
        return out;
    }
}
