package com.stockpilot.common.tenancy;

import java.util.function.Supplier;

/**
 * The organization the current thread works for. Set from the JWT by {@code TenantFilter};
 * Hibernate reads it (via {@link TenantIdentifierResolver}) whenever a session opens.
 *
 * <ul>
 *   <li>{@link #NONE}: nobody is signed in. Tenant queries match nothing (no org has id 0).</li>
 *   <li>{@link #ROOT}: deliberate cross-tenant work (login by email, refresh, invite accept).
 *       Hibernate skips the tenant filter. Use {@code TenantTx.root(...)}, never set it by hand.</li>
 * </ul>
 */
public final class TenantContext {

    public static final long NONE = 0L;
    public static final long ROOT = -1L;

    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    public static long current() {
        Long value = CURRENT.get();
        return value == null ? NONE : value;
    }

    public static void set(long orgId) {
        CURRENT.set(orgId);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static <T> T callAs(long tenant, Supplier<T> work) {
        Long previous = CURRENT.get();
        CURRENT.set(tenant);
        try {
            return work.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }
}
