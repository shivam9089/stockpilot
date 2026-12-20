package com.stockpilot.sales;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesReturnRepository extends JpaRepository<SalesReturn, Long> {

    List<SalesReturn> findByOrderIdOrderByIdAsc(long orderId);
}
