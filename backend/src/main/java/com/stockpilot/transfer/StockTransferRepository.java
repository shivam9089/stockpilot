package com.stockpilot.transfer;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface StockTransferRepository extends JpaRepository<StockTransfer, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from StockTransfer t where t.id = :id")
    Optional<StockTransfer> lock(long id);

    @EntityGraph(attributePaths = {"fromStore", "toStore", "lines"})
    @Query("select t from StockTransfer t where t.id = :id")
    Optional<StockTransfer> findWithLines(long id);
}
