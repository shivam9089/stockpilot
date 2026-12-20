package com.stockpilot.sales;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SalesOrderRepository extends JpaRepository<SalesOrder, Long> {

    /**
     * Every change to an existing order starts here: the row lock serialises pay, cancel, return
     * and the reservation sweep on the same order (e.g. a cashier paying just as the hold expires).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SalesOrder o where o.id = :id")
    Optional<SalesOrder> lock(long id);

    @EntityGraph(attributePaths = {"store", "lines"})
    @Query("select o from SalesOrder o where o.id = :id")
    Optional<SalesOrder> findWithLines(long id);

    @EntityGraph(attributePaths = {"lines"})
    Optional<SalesOrder> findByStoreIdAndIdempotencyKey(long storeId, String idempotencyKey);
}
