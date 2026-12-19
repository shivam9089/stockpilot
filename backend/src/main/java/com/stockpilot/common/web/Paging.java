package com.stockpilot.common.web;

import com.stockpilot.common.error.ApiException;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Builds a Pageable from ?page=0&size=25&sort=-createdAt, allowing only whitelisted sort keys
 * (clients must not be able to sort on arbitrary columns, or on ones without an index).
 */
public final class Paging {

    public static final int MAX_SIZE = 100;

    private Paging() {}

    /** @param sortable public sort key → entity property path */
    public static Pageable of(int page, int size, String sort, Map<String, String> sortable, Sort fallback) {
        if (page < 0) throw ApiException.badRequest("VALIDATION_FAILED", "page must be >= 0");
        if (size < 1 || size > MAX_SIZE) throw ApiException.badRequest("VALIDATION_FAILED", "size must be 1-" + MAX_SIZE);
        Sort order = fallback;
        if (sort != null && !sort.isBlank()) {
            boolean desc = sort.startsWith("-");
            String key = desc ? sort.substring(1) : sort;
            String property = sortable.get(key);
            if (property == null) {
                throw ApiException.badRequest("VALIDATION_FAILED", "Can't sort by '" + key + "'. Allowed: " + sortable.keySet());
            }
            order = Sort.by(desc ? Sort.Direction.DESC : Sort.Direction.ASC, property).and(Sort.by("id"));
        }
        return PageRequest.of(page, size, order);
    }
}
