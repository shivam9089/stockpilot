package com.stockpilot.purchasing;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, Long> {

    /** Serialises changes to one PO (two people receiving the same delivery at once). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseOrder p where p.id = :id")
    Optional<PurchaseOrder> lock(long id);

    @EntityGraph(attributePaths = {"store", "supplier", "lines"})
    @Query("select p from PurchaseOrder p where p.id = :id")
    Optional<PurchaseOrder> findWithLines(long id);
}
