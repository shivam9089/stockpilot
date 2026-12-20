package com.stockpilot.common.error;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Throw from services for expected failures. {@code code} is a stable,
 * machine-readable string the frontend can switch on (e.g. OUT_OF_STOCK).
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, String> headers;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public ApiException(HttpStatus status, String code, String message, Map<String, String> headers) {
        super(message);
        this.status = status;
        this.code = code;
        this.headers = headers;
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found");
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    /** 409 INVALID_STATE_TRANSITION, e.g. "A cancelled order can't become paid". */
    public static ApiException invalidTransition(String noun, Enum<?> from, Enum<?> to) {
        return conflict("INVALID_STATE_TRANSITION", "A " + words(from) + " " + noun + " can't become " + words(to))
                .with("status", from.name());
    }

    private static String words(Enum<?> e) {
        return e.name().toLowerCase().replace('_', ' ');
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException unauthorized(String code, String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, code, message);
    }

    public static ApiException forbidden(String code, String message) {
        return new ApiException(HttpStatus.FORBIDDEN, code, message);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    /** Extra Problem Details members, e.g. which variant was out of stock, for the UI to point at. */
    public ApiException with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    public Map<String, Object> getProperties() {
        return properties;
    }
}
