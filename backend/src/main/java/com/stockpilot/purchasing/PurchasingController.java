package com.stockpilot.purchasing;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import com.stockpilot.purchasing.PurchasingDtos.PoDetail;
import com.stockpilot.purchasing.PurchasingDtos.PoRequest;
import com.stockpilot.purchasing.PurchasingDtos.PoRow;
import com.stockpilot.common.web.ReasonRequest;
import com.stockpilot.purchasing.PurchasingDtos.ReceiptRequest;
import com.stockpilot.purchasing.PurchasingDtos.UpdatePoRequest;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class PurchasingController {

    private final PurchasingService service;

    public PurchasingController(PurchasingService service) {
        this.service = service;
    }

    @GetMapping("/stores/{storeId}/purchase-orders")
    public PageResponse<PoRow> list(@PathVariable long storeId,
            @RequestParam(required = false) PoStatus status,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(defaultValue = "false") boolean open,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > Paging.MAX_SIZE) {
            throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0 and size 1-" + Paging.MAX_SIZE);
        }
        return service.list(storeId, status, supplierId, open, page, size);
    }

    @PostMapping("/stores/{storeId}/purchase-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public PoDetail create(@PathVariable long storeId, @Valid @RequestBody PoRequest req) {
        return service.create(storeId, req);
    }

    @GetMapping("/purchase-orders/{id}")
    public PoDetail get(@PathVariable long id) {
        return service.get(id);
    }

    @Operation(summary = "Replace a draft PO (send the version you loaded)")
    @PutMapping("/purchase-orders/{id}")
    public PoDetail update(@PathVariable long id, @Valid @RequestBody UpdatePoRequest req) {
        return service.update(id, req);
    }

    @Operation(summary = "Mark as sent; emails the PDF to the supplier if they have an email address")
    @PostMapping("/purchase-orders/{id}/send")
    public PoDetail send(@PathVariable long id) {
        return service.send(id);
    }

    @Operation(summary = "Record a delivery (partial or full): creates batches and PURCHASE_RECEIPT movements")
    @PostMapping("/purchase-orders/{id}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public PoDetail receive(@PathVariable long id, @Valid @RequestBody ReceiptRequest req) {
        return service.receive(id, req);
    }

    @Operation(summary = "Cancel (nothing received) or close short (partly received)")
    @PostMapping("/purchase-orders/{id}/cancel")
    public PoDetail cancel(@PathVariable long id, @Valid @RequestBody(required = false) ReasonRequest req) {
        return service.cancel(id, req == null ? null : req.reason());
    }

    @GetMapping(value = "/purchase-orders/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdf(@PathVariable long id) {
        PurchaseOrderPdf.Rendered pdf = service.renderPdf(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(pdf.bytes());
    }
}
