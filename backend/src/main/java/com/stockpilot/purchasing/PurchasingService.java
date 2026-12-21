package com.stockpilot.purchasing;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.catalog.Supplier;
import com.stockpilot.catalog.SupplierRepository;
import com.stockpilot.common.activity.ActivityLog;
import com.stockpilot.common.activity.DocType;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.mail.MailAfterCommit;
import com.stockpilot.common.mail.Mailer;
import com.stockpilot.common.persistence.DocumentNumbers;
import com.stockpilot.common.persistence.Hql;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.inventory.InventoryService;
import com.stockpilot.inventory.InventoryService.StockLine;
import com.stockpilot.inventory.MovementType;
import com.stockpilot.inventory.StockMovement;
import com.stockpilot.purchasing.PurchasingDtos.PoDetail;
import com.stockpilot.purchasing.PurchasingDtos.PoLineDto;
import com.stockpilot.purchasing.PurchasingDtos.PoLineRequest;
import com.stockpilot.purchasing.PurchasingDtos.PoRequest;
import com.stockpilot.purchasing.PurchasingDtos.PoRow;
import com.stockpilot.purchasing.PurchasingDtos.ReceiptDto;
import com.stockpilot.purchasing.PurchasingDtos.ReceiptLineDto;
import com.stockpilot.purchasing.PurchasingDtos.ReceiptLineRequest;
import com.stockpilot.purchasing.PurchasingDtos.ReceiptRequest;
import com.stockpilot.purchasing.PurchasingDtos.PoSupplier;
import com.stockpilot.purchasing.PurchasingDtos.UpdatePoRequest;
import com.stockpilot.store.Store;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purchase orders: draft → sent (PDF emailed to the supplier) → received in one or more deliveries.
 * Every delivery posts PURCHASE_RECEIPT movements into batches (number, expiry, cost) through the
 * same posting path as everything else. Owners and the store's managers only.
 */
@Service
public class PurchasingService {

    @PersistenceContext
    private EntityManager em;

    private final PurchaseOrderRepository pos;
    private final GoodsReceiptRepository receipts;
    private final SupplierRepository suppliers;
    private final ProductVariantRepository variants;
    private final StoreAccessService access;
    private final InventoryService inventory;
    private final DocumentNumbers numbers;
    private final ActivityLog activity;
    private final MailAfterCommit mail;
    private final PurchaseOrderPdf pdf;
    private final OrgClock clock;

    public PurchasingService(PurchaseOrderRepository pos, GoodsReceiptRepository receipts, SupplierRepository suppliers,
            ProductVariantRepository variants, StoreAccessService access, InventoryService inventory,
            DocumentNumbers numbers, ActivityLog activity, MailAfterCommit mail, PurchaseOrderPdf pdf, OrgClock clock) {
        this.pos = pos;
        this.receipts = receipts;
        this.suppliers = suppliers;
        this.variants = variants;
        this.access = access;
        this.inventory = inventory;
        this.numbers = numbers;
        this.activity = activity;
        this.mail = mail;
        this.pdf = pdf;
        this.clock = clock;
    }

    @Transactional
    public PoDetail create(long storeId, PoRequest req) {
        Store store = access.requireManaged(storeId);
        if (!store.isActive()) throw ApiException.conflict("STORE_INACTIVE", "This store is deactivated");
        Supplier supplier = activeSupplier(req.supplierId());
        List<PurchaseOrderLine> lines = buildLines(req.lines());
        PurchaseOrder po = new PurchaseOrder(store, supplier, numbers.next(store, DocumentNumbers.Kind.PURCHASE_ORDER,
                clock.today()), false);
        po.setExpectedDate(req.expectedDate());
        po.setNote(blankToNull(req.note()));
        po.replaceLines(lines);
        pos.save(po);
        activity.record(DocType.PURCHASE_ORDER, po.getId(), "CREATED", ActivityLog.count(lines.size(), "line") + ", " + supplier.getName());
        return detail(po);
    }

    /**
     * Drafted by the nightly reorder job: no signed-in user, so no access check. The job decides
     * store, supplier and quantities; a person reviews and sends it.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PurchaseOrder createAuto(Store store, Supplier supplier, List<PoLineRequest> lines, String why) {
        PurchaseOrder po = new PurchaseOrder(store, supplier, numbers.next(store, DocumentNumbers.Kind.PURCHASE_ORDER,
                clock.today()), true);
        po.replaceLines(buildLines(lines));
        pos.save(po);
        activity.record(DocType.PURCHASE_ORDER, po.getId(), "CREATED", why);
        return po;
    }

    /** Drafts only. Stale version → 409 CONCURRENT_UPDATE (someone else edited it first). */
    @Transactional
    public PoDetail update(long poId, UpdatePoRequest req) {
        PurchaseOrder po = lockManaged(poId);
        if (po.getVersion() != req.version()) {
            throw ApiException.conflict("CONCURRENT_UPDATE", "Someone else changed this order just now. Reload and try again");
        }
        if (po.getStatus() != PoStatus.DRAFT) {
            throw ApiException.conflict("PO_NOT_EDITABLE", "Only draft orders can be edited").with("status", po.getStatus().name());
        }
        po.setSupplier(activeSupplier(req.supplierId()));
        po.setExpectedDate(req.expectedDate());
        po.setNote(blankToNull(req.note()));
        List<PurchaseOrderLine> lines = buildLines(req.lines());
        po.replaceLines(List.of());
        em.flush(); // delete old lines before inserting new ones (unique po + variant)
        po.replaceLines(lines);
        activity.record(DocType.PURCHASE_ORDER, po.getId(), "EDITED", ActivityLog.count(lines.size(), "line"));
        return detail(po);
    }

    /** DRAFT → SENT. Emails the PO as a PDF if the supplier has an address (after commit). */
    @Transactional
    public PoDetail send(long poId) {
        PurchaseOrder po = lockManaged(poId);
        po.moveTo(PoStatus.SENT, clock.now());
        Supplier s = po.getSupplier();
        String detail;
        if (s.getEmail() != null && !s.getEmail().isBlank()) {
            var rendered = pdf.render(po);
            mail.send(s.getEmail(), "Purchase order " + po.getNumber() + " from " + po.getStore().getName(),
                    "Hello " + s.getName() + ",\n\nPlease find our purchase order " + po.getNumber() + " attached"
                            + (po.getExpectedDate() != null ? ", needed by " + po.getExpectedDate() : "") + ".\n\nThank you,\n"
                            + po.getStore().getName(),
                    List.of(new Mailer.Attachment(rendered.fileName(), "application/pdf", rendered.bytes())));
            detail = "Emailed to " + s.getEmail();
        } else {
            detail = "Marked as sent (the supplier has no email address)";
        }
        activity.record(DocType.PURCHASE_ORDER, po.getId(), "SENT", detail);
        return detail(po);
    }

    /**
     * A delivery. Each line names the PO line, a quantity (≤ what is still outstanding) and, for
     * products that track expiry, the batch number and expiry printed on the pack.
     */
    @Transactional
    public PoDetail receive(long poId, ReceiptRequest req) {
        PurchaseOrder po = lockManaged(poId);
        if (!po.getStatus().canMoveTo(PoStatus.RECEIVED)) {
            throw po.getStatus() == PoStatus.DRAFT
                    ? ApiException.conflict("INVALID_STATE_TRANSITION", "Send the order to the supplier before receiving it")
                            .with("status", po.getStatus().name())
                    : ApiException.invalidTransition("purchase order", po.getStatus(), PoStatus.RECEIVED);
        }
        Map<Long, PurchaseOrderLine> byId = po.getLines().stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getId, Function.identity()));
        Map<Long, Integer> qtyByLine = new HashMap<>();
        LocalDate today = clock.today();
        for (ReceiptLineRequest r : req.lines()) {
            PurchaseOrderLine line = byId.get(r.lineId());
            if (line == null) throw ApiException.badRequest("LINE_NOT_FOUND", "Line " + r.lineId() + " is not on this order");
            int total = qtyByLine.merge(r.lineId(), r.qty(), Integer::sum);
            if (total > line.getOutstanding()) {
                throw ApiException.badRequest("RECEIPT_EXCEEDS_ORDERED", "Only " + line.getOutstanding() + " of "
                        + line.getProductName() + " are still outstanding").with("lineId", line.getId());
            }
            boolean tracked = line.getVariant().getProduct().isTracksExpiry();
            if (tracked && (r.batchNo() == null || r.expiryDate() == null)) {
                throw ApiException.badRequest("BATCH_REQUIRED", line.getProductName()
                        + " tracks expiry: enter the batch number and expiry date").with("lineId", line.getId());
            }
            if (r.expiryDate() != null && r.expiryDate().isBefore(today)) {
                throw ApiException.badRequest("EXPIRED_ON_ARRIVAL", "Batch " + r.batchNo() + " of " + line.getProductName()
                        + " expired on " + r.expiryDate()).with("lineId", line.getId());
            }
        }

        GoodsReceipt receipt = receipts.save(new GoodsReceipt(po, blankToNull(req.supplierInvoiceNo()), blankToNull(req.note())));
        // post() handles lines in variant-id order (a stable sort), one movement per incoming line,
        // so sorting the same way lets us pair each movement with its request line.
        List<ReceiptLineRequest> ordered = req.lines().stream()
                .sorted(Comparator.comparingLong(r -> byId.get(r.lineId()).getVariant().getId())).toList();
        List<StockLine> in = ordered.stream().map(r -> {
            PurchaseOrderLine line = byId.get(r.lineId());
            BigDecimal cost = r.unitCost() != null ? r.unitCost() : line.getUnitCost();
            return new StockLine(line.getVariant().getId(), r.qty(), null, r.batchNo(), r.expiryDate(), cost);
        }).toList();
        List<StockMovement> moved = inventory.post(po.getStore(), MovementType.PURCHASE_RECEIPT, "RECEIPT", receipt.getId(), in);
        for (int i = 0; i < ordered.size(); i++) {
            ReceiptLineRequest r = ordered.get(i);
            PurchaseOrderLine line = byId.get(r.lineId());
            line.addReceived(r.qty());
            receipt.addLine(line, moved.get(i).getBatch(), r.qty(), in.get(i).unitCost().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        boolean complete = po.getLines().stream().allMatch(l -> l.getOutstanding() == 0);
        po.moveTo(complete ? PoStatus.RECEIVED : PoStatus.PARTIALLY_RECEIVED, clock.now());
        int units = req.lines().stream().mapToInt(ReceiptLineRequest::qty).sum();
        activity.record(DocType.PURCHASE_ORDER, po.getId(), "RECEIVED", ActivityLog.count(units, "unit") + " in " + ActivityLog.count(qtyByLine.size(), "line")
                + (receipt.getSupplierInvoiceNo() != null ? ", supplier invoice " + receipt.getSupplierInvoiceNo() : "")
                + (complete ? ". Order complete" : ""));
        return detail(po);
    }

    /** Not received yet: cancel. Partly received: close it short (the rest isn't coming). */
    @Transactional
    public PoDetail cancel(long poId, String reason) {
        PurchaseOrder po = lockManaged(poId);
        PoStatus next = po.getStatus() == PoStatus.PARTIALLY_RECEIVED ? PoStatus.CLOSED : PoStatus.CANCELLED;
        po.moveTo(next, clock.now());
        po.setCloseReason(blankToNull(reason));
        activity.record(DocType.PURCHASE_ORDER, po.getId(), next.name(), blankToNull(reason));
        return detail(po);
    }

    @Transactional(readOnly = true)
    public PoDetail get(long poId) {
        PurchaseOrder po = pos.findWithLines(poId).orElseThrow(() -> ApiException.notFound("Purchase order"));
        access.requireManaged(po.getStore().getId());
        return detail(po);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderPdf.Rendered renderPdf(long poId) {
        PurchaseOrder po = pos.findWithLines(poId).orElseThrow(() -> ApiException.notFound("Purchase order"));
        access.requireManaged(po.getStore().getId());
        return pdf.render(po);
    }

    @Transactional(readOnly = true)
    public PageResponse<PoRow> list(long storeId, PoStatus status, Long supplierId, boolean openOnly, int page, int size) {
        access.requireManaged(storeId);
        Hql h = new Hql().where("p.store.id = :storeId").param("storeId", storeId)
                .where("p.status = :status", "status", status)
                .where("p.supplier.id = :supplierId", "supplierId", supplierId);
        if (openOnly) h.where("p.status in :open").param("open", List.of(PoStatus.DRAFT, PoStatus.SENT, PoStatus.PARTIALLY_RECEIVED));
        String select = """
                select p.id, p.number, p.status, s.id, s.name, p.expectedDate,
                       (select count(l) from PurchaseOrderLine l where l.po = p),
                       (select coalesce(sum(l.qtyOrdered), 0) from PurchaseOrderLine l where l.po = p),
                       (select coalesce(sum(l.qtyReceived), 0) from PurchaseOrderLine l where l.po = p),
                       p.totalCost, p.autoGenerated, p.createdAt
                from PurchaseOrder p join p.supplier s
                """;
        List<PoRow> items = h.query(em, select + h.clause() + " order by p.createdAt desc, p.id desc", Object[].class)
                .setFirstResult(page * size).setMaxResults(size).getResultList().stream()
                .map(r -> new PoRow((Long) r[0], (String) r[1], (PoStatus) r[2], (Long) r[3], (String) r[4],
                        (LocalDate) r[5], (Long) r[6], ((Number) r[7]).longValue(), ((Number) r[8]).longValue(),
                        (BigDecimal) r[9], (Boolean) r[10], (Instant) r[11]))
                .toList();
        long total = h.query(em, "select count(p) from PurchaseOrder p" + h.clause(), Long.class).getSingleResult();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    // ---------------------------------------------------------------- internals

    private PurchaseOrder lockManaged(long poId) {
        PurchaseOrder po = pos.lock(poId).orElseThrow(() -> ApiException.notFound("Purchase order"));
        access.requireManaged(po.getStore().getId());
        return po;
    }

    private Supplier activeSupplier(long id) {
        Supplier s = suppliers.findById(id).orElseThrow(() -> ApiException.badRequest("SUPPLIER_NOT_FOUND", "Unknown supplier"));
        if (!s.isActive()) throw ApiException.conflict("SUPPLIER_INACTIVE", s.getName() + " is deactivated");
        return s;
    }

    private List<PurchaseOrderLine> buildLines(List<PoLineRequest> reqs) {
        Set<Long> ids = new HashSet<>();
        for (PoLineRequest l : reqs) {
            if (!ids.add(l.variantId())) throw ApiException.badRequest("DUPLICATE_LINE", "Each item may appear once per order");
        }
        Map<Long, ProductVariant> byId = variants.findAllWithProduct(ids).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        List<PurchaseOrderLine> out = new ArrayList<>();
        for (PoLineRequest l : reqs) {
            ProductVariant v = byId.get(l.variantId());
            if (v == null) throw ApiException.badRequest("VARIANT_NOT_FOUND", "Unknown product variant " + l.variantId());
            if (!v.isActive() || !v.getProduct().isActive()) {
                throw ApiException.conflict("VARIANT_INACTIVE", v.displayName() + " is deactivated").with("variantId", v.getId());
            }
            out.add(new PurchaseOrderLine(v, l.qty(), l.unitCost() != null ? l.unitCost() : v.getCostPrice()));
        }
        return out;
    }

    private PoDetail detail(PurchaseOrder po) {
        var timeline = activity.timeline(DocType.PURCHASE_ORDER, po.getId()); // flushes, so version below is current
        Supplier s = po.getSupplier();
        List<PoLineDto> lines = po.getLines().stream().map(l -> new PoLineDto(l.getId(), l.getLineNo(),
                l.getVariant().getId(), l.getSku(), l.getProductName(), l.getVariantName(),
                l.getVariant().getProduct().isTracksExpiry(), l.getQtyOrdered(), l.getQtyReceived(), l.getUnitCost(),
                l.getLineTotal())).toList();
        List<ReceiptDto> rs = po.getId() == null ? List.of() : receipts.findByPoIdOrderByIdAsc(po.getId()).stream()
                .map(r -> new ReceiptDto(r.getId(), r.getCreatedAt(), r.getSupplierInvoiceNo(), r.getNote(),
                        r.getLines().stream().map(rl -> new ReceiptLineDto(rl.getPoLine().getId(), rl.getBatch().getBatchNo(),
                                rl.getBatch().getExpiryDate(), rl.getQty(), rl.getUnitCost())).toList()))
                .toList();
        return new PoDetail(po.getId(), po.getStore().getId(), po.getStore().getName(),
                new PoSupplier(s.getId(), s.getName(), s.getEmail(), s.getPhone(), s.getGstin()), po.getNumber(),
                po.getStatus(), po.getExpectedDate(), po.getNote(), po.isAutoGenerated(), po.getTotalCost(), po.getSentAt(),
                po.getClosedAt(), po.getCloseReason(), po.getCreatedAt() != null ? po.getCreatedAt() : clock.now(),
                po.getVersion(), lines, rs, timeline);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
