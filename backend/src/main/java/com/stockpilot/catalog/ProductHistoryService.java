package com.stockpilot.catalog;

import com.stockpilot.catalog.CatalogDtos.HistoryEntry;
import com.stockpilot.common.audit.AuditRevision;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.RevisionType;
import org.hibernate.envers.query.AuditEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Who changed what, when" for a product and its variants, read from the Envers audit tables.
 * Each revision is turned into a field-level diff against the previous revision of the same row.
 */
@Service
public class ProductHistoryService {

    private final EntityManager em;
    private final ProductRepository products;
    private final UserRepository users;

    public ProductHistoryService(EntityManager em, ProductRepository products, UserRepository users) {
        this.em = em;
        this.products = products;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public List<HistoryEntry> history(long productId) {
        // Tenant check first: the audit tables themselves aren't tenant-filtered.
        if (!products.existsById(productId)) throw ApiException.notFound("Product");
        var reader = AuditReaderFactory.get(em);

        List<Raw> raw = new ArrayList<>();
        @SuppressWarnings("unchecked")
        List<Object[]> productRevs = reader.createQuery().forRevisionsOfEntity(Product.class, false, true)
                .add(AuditEntity.id().eq(productId)).addOrder(AuditEntity.revisionNumber().asc()).getResultList();
        for (Object[] r : productRevs) {
            Product p = (Product) r[0];
            raw.add(new Raw("PRODUCT", productId, p.getName(), (AuditRevision) r[1], (RevisionType) r[2], snapshot(p)));
        }
        @SuppressWarnings("unchecked")
        List<Object[]> variantRevs = reader.createQuery().forRevisionsOfEntity(ProductVariant.class, false, true)
                .add(AuditEntity.relatedId("product").eq(productId))
                .addOrder(AuditEntity.revisionNumber().asc()).getResultList();
        for (Object[] r : variantRevs) {
            ProductVariant v = (ProductVariant) r[0];
            raw.add(new Raw("VARIANT", v.getId(), v.getName() + " (" + v.getSku() + ")", (AuditRevision) r[1],
                    (RevisionType) r[2], snapshot(v)));
        }

        Map<Long, String> names = users.findAllById(raw.stream().map(x -> x.rev().getUserId()).filter(Objects::nonNull)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(AppUser::getId, AppUser::getName));

        List<HistoryEntry> out = new ArrayList<>();
        Map<String, Map<String, Object>> previous = new HashMap<>();
        raw.sort(Comparator.comparing((Raw x) -> x.rev().getId()).thenComparing(Raw::entity));
        for (Raw x : raw) {
            String key = x.entity() + ":" + x.id();
            Map<String, Object> before = previous.getOrDefault(key, Map.of());
            Map<String, List<Object>> changes = new LinkedHashMap<>();
            if (x.type() != RevisionType.DEL) {
                x.snapshot().forEach((field, now) -> {
                    Object was = before.get(field);
                    if (!Objects.equals(normalize(was), normalize(now)) && !(x.type() == RevisionType.ADD && now == null)) {
                        changes.put(field, java.util.Arrays.asList(was, now));
                    }
                });
            }
            previous.put(key, x.snapshot());
            if (x.type() == RevisionType.MOD && changes.isEmpty()) continue; // e.g. only the version moved
            Long userId = x.rev().getUserId();
            out.add(new HistoryEntry(x.rev().getId(), Instant.ofEpochMilli(x.rev().getTimestamp()), userId,
                    userId == null ? null : names.get(userId), x.entity(), x.id(), x.label(), action(x.type()), changes));
        }
        out.sort(Comparator.comparing(HistoryEntry::revision).reversed());
        return out;
    }

    private record Raw(String entity, long id, String label, AuditRevision rev, RevisionType type,
            Map<String, Object> snapshot) {}

    private static String action(RevisionType t) {
        return switch (t) {
            case ADD -> "CREATED";
            case MOD -> "UPDATED";
            case DEL -> "DELETED";
        };
    }

    /** BigDecimal 12.5 vs 12.50 shouldn't show up as a change. */
    private static Object normalize(Object o) {
        return o instanceof java.math.BigDecimal d ? d.stripTrailingZeros() : o;
    }

    private static Map<String, Object> snapshot(Product p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", p.getName());
        m.put("brand", p.getBrand());
        m.put("category", idOf(p.getCategory(), Category::getId));
        m.put("supplier", idOf(p.getSupplier(), Supplier::getId));
        m.put("hsnCode", p.getHsnCode());
        m.put("gstRate", p.getGstRate());
        m.put("unit", p.getUnit());
        m.put("tracksExpiry", p.isTracksExpiry());
        m.put("active", p.isActive());
        return m;
    }

    private static Map<String, Object> snapshot(ProductVariant v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sku", v.getSku());
        m.put("barcode", v.getBarcode());
        m.put("name", v.getName());
        m.put("mrp", v.getMrp());
        m.put("sellPrice", v.getSellPrice());
        m.put("costPrice", v.getCostPrice());
        m.put("reorderLevel", v.getReorderLevel());
        m.put("reorderQty", v.getReorderQty());
        m.put("active", v.isActive());
        return m;
    }

    private static <T> Long idOf(T entity, Function<T, Long> id) {
        return entity == null ? null : id.apply(entity);
    }
}
