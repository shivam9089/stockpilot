package com.stockpilot.sales;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import com.stockpilot.sales.SalesDtos.CancelRequest;
import com.stockpilot.sales.SalesDtos.CheckoutRequest;
import com.stockpilot.sales.SalesDtos.CreateOrderRequest;
import com.stockpilot.sales.SalesDtos.OrderDetail;
import com.stockpilot.sales.SalesDtos.OrderRow;
import com.stockpilot.sales.SalesDtos.PayRequest;
import com.stockpilot.sales.SalesDtos.ReturnRequest;
import com.stockpilot.sales.SalesDtos.SalesSummary;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** POS and orders. Any role may sell in its stores; role-specific rules (cancel paid, late returns) live in the service. */
@RestController
@RequestMapping("/api/v1")
public class SalesController {

    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String REPLAYED = "Idempotent-Replayed";

    private final SalesService sales;
    private final OrderViews views;
    private final InvoicePdf invoices;

    public SalesController(SalesService sales, OrderViews views, InvoicePdf invoices) {
        this.sales = sales;
        this.views = views;
        this.invoices = invoices;
    }

    @Operation(summary = "Counter sale in one step: create, reserve and pay",
            description = "Requires an Idempotency-Key header. Repeating the request with the same key returns the "
                    + "original order (header Idempotent-Replayed: true); a different body with the same key is 422.")
    @PostMapping("/stores/{storeId}/checkout")
    public ResponseEntity<OrderDetail> checkout(@PathVariable long storeId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @Valid @RequestBody CheckoutRequest req) {
        SalesService.Result r = sales.checkout(storeId, key, req);
        return ResponseEntity.status(HttpStatus.CREATED).header(REPLAYED, String.valueOf(r.replayed())).body(r.order());
    }

    @Operation(summary = "Start a bill to pay later; hold=true reserves its stock for app.sales.reservation-ttl")
    @PostMapping("/stores/{storeId}/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderDetail create(@PathVariable long storeId, @Valid @RequestBody CreateOrderRequest req) {
        return sales.create(storeId, req);
    }

    @GetMapping("/stores/{storeId}/orders")
    public PageResponse<OrderRow> list(@PathVariable long storeId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > Paging.MAX_SIZE) {
            throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0 and size 1-" + Paging.MAX_SIZE);
        }
        return views.list(storeId, status, q, from, to, page, size);
    }

    @Operation(summary = "Takings for one day (default today, org timezone): gross, refunds, net by payment method")
    @GetMapping("/stores/{storeId}/sales/summary")
    public SalesSummary summary(@PathVariable long storeId, @RequestParam(required = false) LocalDate day) {
        return views.summary(storeId, day);
    }

    @GetMapping("/orders/{orderId}")
    public OrderDetail get(@PathVariable long orderId) {
        return views.get(orderId);
    }

    @PostMapping("/orders/{orderId}/reserve")
    public OrderDetail reserve(@PathVariable long orderId) {
        return sales.reserve(orderId);
    }

    @PostMapping("/orders/{orderId}/pay")
    public OrderDetail pay(@PathVariable long orderId, @Valid @RequestBody PayRequest req) {
        return sales.pay(orderId, req.payments());
    }

    @Operation(summary = "Cancel. Unpaid: releases held stock. Paid (manager): restocks and refunds everything")
    @PostMapping("/orders/{orderId}/cancel")
    public OrderDetail cancel(@PathVariable long orderId, @Valid @RequestBody(required = false) CancelRequest req) {
        return sales.cancel(orderId, req == null ? null : req.reason());
    }

    @Operation(summary = "Return some or all units; same day for anyone, later for managers")
    @PostMapping("/orders/{orderId}/returns")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderDetail createReturn(@PathVariable long orderId, @Valid @RequestBody ReturnRequest req) {
        return sales.createReturn(orderId, req);
    }

    @GetMapping(value = "/orders/{orderId}/invoice.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> invoice(@PathVariable long orderId,
            @RequestParam(defaultValue = "false") boolean download) {
        InvoicePdf.Rendered pdf = invoices.render(orderId);
        ContentDisposition cd = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(pdf.fileName()).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(pdf.bytes());
    }
}
