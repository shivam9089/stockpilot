package com.stockpilot.inventory;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.persistence.Hql;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.inventory.InventoryDtos.BatchRow;
import com.stockpilot.inventory.InventoryDtos.MovementRow;
import com.stockpilot.inventory.InventoryDtos.StockDetail;
import com.stockpilot.inventory.InventoryDtos.StockRow;
import com.stockpilot.inventory.InventoryDtos.StockSummary;
import com.stockpilot.inventory.InventoryDtos.StoreStock;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read models for inventory screens: HQL projections straight into DTOs (no entity graphs to
 * load, one query per screen section). Every entity in these queries is tenant-filtered.
 */
@Service
@Transactional(readOnly = true)
public class StockQueryService {

    public record StockFilter(String q, Long categoryId, boolean lowStock, Integer expiringWithinDays) {}

    private static final String STOCK_SELECT = """
            select v.id, v.sku, v.name, p.id, p.name, p.brand, c.name, p.unit, p.tracksExpiry,
                   coalesce(sl.onHand, 0), coalesce(sl.reserved, 0), v.reorderLevel,
                   (select min(b.expiryDate) from Batch b
                     where b.store.id = :storeId and b.variant = v and b.qtyOnHand > 0),
                   v.sellPrice, v.costPrice, sl.id
            """;
    private static final String STOCK_FROM = """
            from ProductVariant v join v.product p left join p.category c
            left join StockLevel sl on sl.variant = v and sl.store.id = :storeId
            """;

    /**
     * Low = stocked here (has a stock row) and at/below its reorder level. Items this store has
     * never carried are "not stocked", not "low": otherwise every new catalog item looks urgent.
     */
    private static final String LOW_STOCK = "sl.id is not null and v.reorderLevel > 0 and sl.onHand <= v.reorderLevel";

    private final EntityManager em;
    private final OrganizationRepository orgs;
    private final StoreRepository stores;

    public StockQueryService(EntityManager em, OrganizationRepository orgs, StoreRepository stores) {
        this.em = em;
        this.orgs = orgs;
        this.stores = stores;
    }

    /** Every active variant with its stock in this store (zero if it never had any). */
    public PageResponse<StockRow> stock(long storeId, StockFilter f, int page, int size, String sort) {
        Hql h = stockFilter(storeId, f);
        String order = switch (sort == null ? "name" : sort) {
            case "name" -> " order by p.name, v.name, v.id";
            case "onHand" -> " order by coalesce(sl.onHand, 0), p.name, v.id";
            case "-onHand" -> " order by coalesce(sl.onHand, 0) desc, p.name, v.id";
            default -> throw ApiException.badRequest("VALIDATION_FAILED", "sort must be name, onHand or -onHand");
        };
        List<Object[]> rows = h.query(em, STOCK_SELECT + STOCK_FROM + h.clause() + order, Object[].class)
                .setFirstResult(page * size).setMaxResults(size).getResultList();
        long total = h.query(em, "select count(v) " + STOCK_FROM + h.clause(), Long.class).getSingleResult();
        List<StockRow> items = rows.stream().map(StockQueryService::stockRow).toList();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    public StockSummary summary(long storeId) {
        LocalDate today = today();
        Object[] totals = em.createQuery("select coalesce(sum(b.qtyOnHand), 0), coalesce(sum(b.qtyOnHand * b.costPrice), 0) "
                        + "from Batch b where b.store.id = :s", Object[].class)
                .setParameter("s", storeId).getSingleResult();
        long low = em.createQuery("select count(v) " + STOCK_FROM + " where v.active = true and p.active = true and "
                        + LOW_STOCK, Long.class)
                .setParameter("storeId", storeId).getSingleResult();
        long expiring = em.createQuery("select count(b) from Batch b where b.store.id = :s and b.qtyOnHand > 0 "
                        + "and b.expiryDate >= :today and b.expiryDate <= :soon", Long.class)
                .setParameter("s", storeId).setParameter("today", today).setParameter("soon", today.plusDays(30))
                .getSingleResult();
        long expired = em.createQuery("select count(b) from Batch b where b.store.id = :s and b.qtyOnHand > 0 "
                        + "and b.expiryDate < :today", Long.class)
                .setParameter("s", storeId).setParameter("today", today).getSingleResult();
        long variants = em.createQuery("select count(v) from ProductVariant v where v.active = true and v.product.active = true",
                Long.class).getSingleResult();
        return new StockSummary(variants, ((Number) totals[0]).longValue(), (BigDecimal) totals[1], low, expiring,
                expired, today);
    }

    public StockDetail detail(long storeId, long variantId) {
        Hql h = new Hql().where("v.id = :variantId").param("variantId", variantId).param("storeId", storeId);
        List<Object[]> rows = h.query(em, STOCK_SELECT + STOCK_FROM + h.clause(), Object[].class).getResultList();
        if (rows.isEmpty()) throw ApiException.notFound("Variant");
        LocalDate today = today();
        List<BatchRow> batches = em.createQuery("select b from Batch b where b.store.id = :s and b.variant.id = :v "
                        + "and b.qtyOnHand > 0 order by b.expiryDate asc nulls last, b.id", Batch.class)
                .setParameter("s", storeId).setParameter("v", variantId).getResultList().stream()
                .map(b -> new BatchRow(b.getId(), b.getBatchNo(), b.getExpiryDate(), b.getQtyOnHand(), b.getCostPrice(),
                        b.getExpiryDate() != null && b.getExpiryDate().isBefore(today)))
                .toList();
        List<MovementRow> recent = movements(storeId, variantId, null, null, null, 0, 20).items();
        return new StockDetail(stockRow(rows.getFirst()), batches, recent);
    }

    /** This variant in every store the caller may see. */
    public List<StoreStock> acrossStores(long variantId) {
        AuthUser me = CurrentUser.get();
        Set<Long> visible = me.isOwner() ? null
                : stores.findAssignedTo(me.userId()).stream().map(Store::getId).collect(Collectors.toSet());
        return em.createQuery("""
                        select s.id, s.code, s.name, sl.onHand, sl.reserved,
                               (select min(b.expiryDate) from Batch b
                                 where b.store = s and b.variant = sl.variant and b.qtyOnHand > 0)
                        from StockLevel sl join sl.store s where sl.variant.id = :v order by s.name
                        """, Object[].class)
                .setParameter("v", variantId).getResultList().stream()
                .filter(r -> visible == null || visible.contains((Long) r[0]))
                .map(r -> new StoreStock((Long) r[0], (String) r[1], (String) r[2], (Integer) r[3], (Integer) r[4],
                        (Integer) r[3] - (Integer) r[4], (LocalDate) r[5]))
                .toList();
    }

    /** The ledger, newest first. */
    public PageResponse<MovementRow> movements(long storeId, Long variantId, MovementType type, Instant from, Instant to,
            int page, int size) {
        Hql h = new Hql().where("m.store.id = :storeId").param("storeId", storeId)
                .where("m.variant.id = :variantId", "variantId", variantId)
                .where("m.type = :type", "type", type)
                .where("m.createdAt >= :from", "from", from)
                .where("m.createdAt < :to", "to", to);
        String select = """
                select m.id, m.createdAt, m.type, v.id, v.sku, p.name, v.name, b.batchNo, b.expiryDate,
                       m.qtyDelta, m.balanceAfter, m.refType, m.refId, u.name
                from StockMovement m join m.variant v join v.product p join m.batch b
                left join AppUser u on u.id = m.createdBy
                """;
        List<MovementRow> items = h.query(em, select + h.clause() + " order by m.createdAt desc, m.id desc", Object[].class)
                .setFirstResult(page * size).setMaxResults(size).getResultList().stream()
                .map(r -> new MovementRow((Long) r[0], (Instant) r[1], (MovementType) r[2], (Long) r[3], (String) r[4],
                        (String) r[5], (String) r[6], (String) r[7], (LocalDate) r[8], (Integer) r[9], (Integer) r[10],
                        (String) r[11], (Long) r[12], (String) r[13]))
                .toList();
        long total = h.query(em, "select count(m) from StockMovement m" + h.clause(), Long.class).getSingleResult();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    /** "Today" in the organization's timezone, not the server's (expiry is a calendar date). */
    public LocalDate today() {
        String tz = orgs.findById(CurrentUser.get().orgId()).map(o -> o.getTimezone()).orElse("Asia/Kolkata");
        return LocalDate.now(ZoneId.of(tz));
    }

    private Hql stockFilter(long storeId, StockFilter f) {
        Hql h = new Hql().param("storeId", storeId).where("v.active = true and p.active = true");
        if (f.q() != null && !f.q().isBlank()) {
            String term = f.q().trim().toLowerCase(Locale.ROOT);
            h.where("(lower(p.name) like :like escape '\\' or lower(p.brand) like :like escape '\\' "
                    + "or lower(v.sku) = :term or v.barcode = :code)")
                    .param("like", "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
                    .param("term", term).param("code", f.q().trim());
        }
        h.where("p.category.id = :categoryId", "categoryId", f.categoryId());
        if (f.lowStock()) h.where(LOW_STOCK);
        if (f.expiringWithinDays() != null) {
            h.where("exists (select 1 from Batch b where b.store.id = :storeId and b.variant = v and b.qtyOnHand > 0 "
                    + "and b.expiryDate <= :expiryBy)", "expiryBy", today().plusDays(f.expiringWithinDays()));
        }
        return h;
    }

    private static StockRow stockRow(Object[] r) {
        int onHand = (Integer) r[9];
        int reserved = (Integer) r[10];
        int reorder = (Integer) r[11];
        boolean stocked = r[15] != null;
        return new StockRow((Long) r[0], (String) r[1], (String) r[2], (Long) r[3], (String) r[4], (String) r[5],
                (String) r[6], (String) r[7], (Boolean) r[8], stocked, onHand, reserved, onHand - reserved, reorder,
                stocked && reorder > 0 && onHand <= reorder, (LocalDate) r[12], (BigDecimal) r[13], (BigDecimal) r[14]);
    }
}
