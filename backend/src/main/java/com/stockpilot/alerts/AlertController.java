package com.stockpilot.alerts;

import com.stockpilot.alerts.AlertDtos.AlertRow;
import com.stockpilot.alerts.AlertDtos.AlertSummary;
import com.stockpilot.alerts.AlertDtos.Status;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.common.web.Paging;
import com.stockpilot.common.web.ReasonRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class AlertController {

    private final AlertService alerts;

    public AlertController(AlertService alerts) {
        this.alerts = alerts;
    }

    @GetMapping("/stores/{storeId}/alerts")
    public PageResponse<AlertRow> list(@PathVariable long storeId,
            @RequestParam(defaultValue = "OPEN") Status status,
            @RequestParam(required = false) AlertType type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        if (page < 0 || size < 1 || size > Paging.MAX_SIZE) {
            throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0 and size 1-" + Paging.MAX_SIZE);
        }
        return alerts.list(storeId, status, type, page, size);
    }

    /** Open alert counts for the header badge. */
    @GetMapping("/stores/{storeId}/alerts/summary")
    public AlertSummary summary(@PathVariable long storeId) {
        return alerts.summary(storeId);
    }

    @PostMapping("/alerts/{id}/resolve")
    public AlertRow resolve(@PathVariable long id, @Valid @RequestBody(required = false) ReasonRequest req) {
        return alerts.resolve(id, req == null ? null : req.reason());
    }
}
