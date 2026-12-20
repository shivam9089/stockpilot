package com.stockpilot.purchasing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GoodsReceiptRepository extends JpaRepository<GoodsReceipt, Long> {

    List<GoodsReceipt> findByPoIdOrderByIdAsc(long poId);
}
