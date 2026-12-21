package com.stockpilot.common.error;

import com.stockpilot.common.web.RequestIdFilter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error leaves the API as RFC 9457 Problem Details with two extra
 * properties: {@code code} (stable error code) and {@code requestId}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ObjectProvider<MeterRegistry> meters;

    /** Optional registry: MVC test slices have none. */
    public GlobalExceptionHandler(ObjectProvider<MeterRegistry> meters) {
        this.meters = meters;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        // Codes are a fixed set, so this is safe as a tag: OUT_OF_STOCK, CONCURRENT_UPDATE, RATE_LIMITED...
        meters.ifAvailable(m -> m.counter("stockpilot.api.errors", "code", ex.getCode()).increment());
        HttpHeaders headers = new HttpHeaders();
        ex.getHeaders().forEach(headers::add);
        ProblemDetail body = problem(ex.getStatus(), ex.getCode(), ex.getMessage());
        ex.getProperties().forEach(body::setProperty);
        return ResponseEntity.status(ex.getStatus()).headers(headers).body(body);
    }

    /** Thrown by @PreAuthorize when the role doesn't match. */
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail handleDenied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "You don't have permission to do this");
    }

    /** DB constraint name → API error, for races that slip past the service's own checks. */
    private static final Map<String, String[]> CONSTRAINTS = Map.of(
            "uq_variants_org_sku", new String[] {"DUPLICATE_SKU", "Another variant already uses this SKU"},
            "uq_variants_org_barcode", new String[] {"DUPLICATE_BARCODE", "Another variant already uses this barcode"},
            "uq_users_email", new String[] {"EMAIL_TAKEN", "An account with this email already exists"},
            "uq_stores_org_code", new String[] {"STORE_CODE_TAKEN", "Store code already in use"},
            "uq_categories_org_name", new String[] {"DUPLICATE_CATEGORY", "A category with this name already exists"},
            "ck_stock_levels_quantities", new String[] {"INSUFFICIENT_STOCK", "Not enough stock"});

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail handleIntegrity(DataIntegrityViolationException ex) {
        String message = String.valueOf(ex.getMostSpecificCause().getMessage());
        for (var entry : CONSTRAINTS.entrySet()) {
            if (message.contains(entry.getKey())) {
                return problem(HttpStatus.CONFLICT, entry.getValue()[0], entry.getValue()[1]);
            }
        }
        log.warn("Integrity violation: {}", message);
        return problem(HttpStatus.CONFLICT, "CONFLICT", "This conflicts with existing data");
    }

    /** @Version check failed: someone else saved this row since it was read. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ProblemDetail handleOptimistic(ObjectOptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "CONCURRENT_UPDATE", "Someone else changed this just now. Reload and try again");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled error", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Something went wrong");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> fields = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(e -> fields.putIfAbsent(e.getField(), e.getDefaultMessage()));
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed");
        body.setProperty("fields", fields);
        return ResponseEntity.badRequest().body(body);
    }

    /** Framework errors (404 route, 405, bad JSON...) get a code and requestId too. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(
            Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (body instanceof ProblemDetail pd && pd.getProperties() == null) {
            pd.setProperty("code", HttpStatus.valueOf(statusCode.value()).name());
            pd.setProperty("requestId", MDC.get(RequestIdFilter.MDC_KEY));
        }
        return super.createResponseEntity(body, headers, statusCode, request);
    }

    static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setProperty("code", code);
        pd.setProperty("requestId", MDC.get(RequestIdFilter.MDC_KEY));
        return pd;
    }
}
