package com.stockpilot.transfer;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import com.stockpilot.transfer.TransferDtos.QtyRequest;
import com.stockpilot.common.web.ReasonRequest;
import com.stockpilot.transfer.TransferDtos.TransferDetail;
import com.stockpilot.transfer.TransferDtos.TransferRequest;
import com.stockpilot.transfer.TransferDtos.TransferRow;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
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

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class TransferController {

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    @Operation(summary = "Transfers into and/or out of a store; direction = IN, OUT or empty for both")
    @GetMapping("/stores/{storeId}/transfers")
    public PageResponse<TransferRow> list(@PathVariable long storeId,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) TransferStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        if (page < 0 || size < 1 || size > Paging.MAX_SIZE) {
            throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0 and size 1-" + Paging.MAX_SIZE);
        }
        if (direction != null && !direction.isBlank() && !direction.equals("IN") && !direction.equals("OUT")) {
            throw ApiException.badRequest("VALIDATION_FAILED", "direction must be IN or OUT");
        }
        return service.list(storeId, direction == null || direction.isBlank() ? null : direction, status, page, size);
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public TransferDetail create(@Valid @RequestBody TransferRequest req) {
        return service.create(req);
    }

    @GetMapping("/transfers/{id}")
    public TransferDetail get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/transfers/{id}/approve")
    public TransferDetail approve(@PathVariable long id) {
        return service.approve(id);
    }

    @PostMapping("/transfers/{id}/reject")
    public TransferDetail reject(@PathVariable long id, @Valid @RequestBody(required = false) ReasonRequest req) {
        return service.reject(id, req == null ? null : req.reason());
    }

    @PostMapping("/transfers/{id}/cancel")
    public TransferDetail cancel(@PathVariable long id, @Valid @RequestBody(required = false) ReasonRequest req) {
        return service.cancel(id, req == null ? null : req.reason());
    }

    @Operation(summary = "Send it: TRANSFER_OUT at the source (FEFO). Lines left out ship the full requested quantity")
    @PostMapping("/transfers/{id}/dispatch")
    public TransferDetail dispatch(@PathVariable long id, @Valid @RequestBody(required = false) QtyRequest req) {
        return service.dispatch(id, req == null ? null : req.lines(), req == null ? null : req.note());
    }

    @Operation(summary = "Receive it: TRANSFER_IN at the destination. Lines left out arrive in full; less = shortfall")
    @PostMapping("/transfers/{id}/receive")
    public TransferDetail receive(@PathVariable long id, @Valid @RequestBody(required = false) QtyRequest req) {
        return service.receive(id, req == null ? null : req.lines(), req == null ? null : req.note());
    }
}
