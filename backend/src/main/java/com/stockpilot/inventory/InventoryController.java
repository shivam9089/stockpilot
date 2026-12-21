package com.stockpilot.inventory;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import com.stockpilot.inventory.InventoryDtos.AdjustmentRequest;
import com.stockpilot.inventory.InventoryDtos.AdjustmentResponse;
import com.stockpilot.inventory.InventoryDtos.MovementRow;
import com.stockpilot.inventory.InventoryDtos.StockDetail;
import com.stockpilot.inventory.InventoryDtos.StockRow;
import com.stockpilot.inventory.InventoryDtos.StockSummary;
import com.stockpilot.inventory.InventoryDtos.StoreStock;
import com.stockpilot.inventory.StockQueryService.StockFilter;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Every store-scoped endpoint checks store access first (owners: any store; others: assigned). */
@RestController
@RequestMapping("/api/v1")
public class InventoryController {

    private final StoreAccessService access;
    private final StockQueryService queries;
    private final AdjustmentService adjustments;

    public InventoryController(StoreAccessService access, StockQueryService queries, AdjustmentService adjustments) {
        this.access = access;
        this.queries = queries;
        this.adjustments = adjustments;
    }

    @GetMapping("/stores/{storeId}/stock")
    public PageResponse<StockRow> stock(@PathVariable long storeId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(defaultValue = "false") boolean lowStock,
            @RequestParam(required = false) Integer expiringWithinDays,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        access.require(storeId);
        checkPage(page, size);
        if (expiringWithinDays != null && (expiringWithinDays < 0 || expiringWithinDays > 3650)) {
            throw ApiException.badRequest("VALIDATION_FAILED", "expiringWithinDays must be 0-3650");
        }
        return queries.stock(storeId, new StockFilter(q, categoryId, lowStock, expiringWithinDays), page, size, sort);
    }

    @GetMapping("/stores/{storeId}/stock/summary")
    public StockSummary summary(@PathVariable long storeId) {
        access.require(storeId);
        return queries.summary(storeId);
    }

    @GetMapping("/stores/{storeId}/stock/{variantId}")
    public StockDetail detail(@PathVariable long storeId, @PathVariable long variantId) {
        access.require(storeId);
        return queries.detail(storeId, variantId);
    }

    @GetMapping("/variants/{variantId}/stock")
    public List<StoreStock> acrossStores(@PathVariable long variantId) {
        return queries.acrossStores(variantId);
    }

    @GetMapping("/stores/{storeId}/movements")
    public PageResponse<MovementRow> movements(@PathVariable long storeId,
            @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) MovementType type,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        access.require(storeId);
        checkPage(page, size);
        return queries.movements(storeId, variantId, type, from, to, page, size);
    }

    @PostMapping("/stores/{storeId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public AdjustmentResponse adjust(@PathVariable long storeId, @Valid @RequestBody AdjustmentRequest req) {
        return adjustments.create(storeId, req);
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > Paging.MAX_SIZE) {
            throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0 and size 1-" + Paging.MAX_SIZE);
        }
    }
}
