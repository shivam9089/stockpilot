package com.stockpilot.common.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tiny builder for optional filters: only the filters that are present become SQL, so there are
 * no "(:p is null or …)" tricks (which defeat indexes and confuse Postgres about parameter types).
 */
public final class Hql {

    private final List<String> where = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();

    public Hql where(String condition) {
        where.add(condition);
        return this;
    }

    public Hql where(String condition, String param, Object value) {
        if (value != null) {
            where.add(condition);
            params.put(param, value);
        }
        return this;
    }

    public Hql param(String name, Object value) {
        params.put(name, value);
        return this;
    }

    /** For native queries, where the caller binds parameters itself. */
    public Map<String, Object> params() {
        return params;
    }

    public String clause() {
        return where.isEmpty() ? "" : " where " + String.join(" and ", where);
    }

    public <T> TypedQuery<T> query(EntityManager em, String hql, Class<T> type) {
        TypedQuery<T> q = em.createQuery(hql, type);
        params.forEach((k, v) -> {
            if (hql.contains(":" + k)) q.setParameter(k, v);
        });
        return q;
    }
}
