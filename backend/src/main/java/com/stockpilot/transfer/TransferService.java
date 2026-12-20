package com.stockpilot.transfer;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.common.activity.ActivityLog;
import com.stockpilot.common.activity.DocType;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.persistence.DocumentNumbers;
import com.stockpilot.common.persistence.Hql;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.inventory.InventoryService;
import com.stockpilot.inventory.InventoryService.StockLine;
import com.stockpilot.inventory.MovementType;
import com.stockpilot.inventory.StockMovement;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.transfer.StockTransferLine.TransferBatch;
import com.stockpilot.transfer.TransferDtos.Action;
import com.stockpilot.transfer.TransferDtos.BatchDto;
import com.stockpilot.transfer.TransferDtos.LineQty;
import com.stockpilot.transfer.TransferDtos.TransferStore;
import com.stockpilot.transfer.TransferDtos.TransferDetail;
import com.stockpilot.transfer.TransferDtos.TransferLineDto;
import com.stockpilot.transfer.TransferDtos.TransferLineRequest;
import com.stockpilot.transfer.TransferDtos.TransferRequest;
import com.stockpilot.transfer.TransferDtos.TransferRow;
import com.stockpilot.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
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
 * Moving stock between two stores of the same organization.
 * <ul>
 *   <li>request: a manager of either store; approve/reject and dispatch: the source store;
 *       receive: the destination store; cancel (before dispatch): either side. Owners: anything.</li>
 *   <li>dispatch posts TRANSFER_OUT at the source (FEFO, never expired batches) and remembers the
 *       batches; receive posts TRANSFER_IN at the destination into the same batch numbers and
 *       expiries. Units sent but not received are the transit variance (shortfall), kept per line.</li>
 * </ul>
 */
@Service
public class TransferService {

    @PersistenceContext
    private EntityManager em;

    private final StockTransferRepository transfers;
    private final StoreRepository stores;
    private final UserRepository users;
    private final ProductVariantRepository variants;
    private final StoreAccessService access;
    private final InventoryService inventory;
    private final DocumentNumbers numbers;
    private final ActivityLog activity;
    private final OrgClock clock;

    public TransferService(StockTransferRepository transfers, StoreRepository stores, UserRepository users,
            ProductVariantRepository variants, StoreAccessService access, InventoryService inventory,
            DocumentNumbers numbers, ActivityLog activity, OrgClock clock) {
        this.transfers = transfers;
        this.stores = stores;
        this.users = users;
        this.variants = variants;
        this.access = access;
        this.inventory = inventory;
        this.numbers = numbers;
        this.activity = activity;
        this.clock = clock;
    }

    @Transactional
    public TransferDetail create(TransferRequest req) {
        if (req.fromStoreId().equals(req.toStoreId())) {
            throw ApiException.badRequest("SAME_STORE", "Pick two different stores");
        }
        Store from = stores.findById(req.fromStoreId()).orElseThrow(() -> ApiException.notFound("Store"));
        Store to = stores.findById(req.toStoreId()).orElseThrow(() -> ApiException.notFound("Store"));
        if (!manages(from) && !manages(to)) {
            throw ApiException.forbidden("STORE_ACCESS_DENIED", "You can only request transfers into or out of your stores");
        }
        if (!from.isActive() || !to.isActive()) throw ApiException.conflict("STORE_INACTIVE", "One of the stores is deactivated");

        Set<Long> ids = new HashSet<>();
        for (TransferLineRequest l : req.lines()) {
            if (!ids.add(l.variantId())) throw ApiException.badRequest("DUPLICATE_LINE", "Each item may appear once");
        }
        Map<Long, ProductVariant> byId = variants.findAllWithProduct(ids).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        StockTransfer t = new StockTransfer(from, to, numbers.next(from, DocumentNumbers.Kind.TRANSFER, clock.today()),
                blankToNull(req.note()));
        for (TransferLineRequest l : req.lines()) {
            ProductVariant v = byId.get(l.variantId());
            if (v == null) throw ApiException.badRequest("VARIANT_NOT_FOUND", "Unknown product variant " + l.variantId());
            t.addLine(new StockTransferLine(v, l.qty()));
        }
        transfers.save(t);
        activity.record(DocType.TRANSFER, t.getId(), "REQUESTED", ActivityLog.count(req.lines().size(), "line") + ", " + from.getCode()
                + " → " + to.getCode());
        return detail(t);
    }

    @Transactional
    public TransferDetail approve(long id) {
        StockTransfer t = lock(id);
        requireManages(t.getFromStore(), "Only the sending store can approve");
        t.moveTo(TransferStatus.APPROVED, clock.now());
        activity.record(DocType.TRANSFER, t.getId(), "APPROVED", null);
        return detail(t);
    }

    @Transactional
    public TransferDetail reject(long id, String reason) {
        StockTransfer t = lock(id);
        requireManages(t.getFromStore(), "Only the sending store can reject");
        t.moveTo(TransferStatus.REJECTED, clock.now());
        t.setClosedReason(blankToNull(reason));
        activity.record(DocType.TRANSFER, t.getId(), "REJECTED", blankToNull(reason));
        return detail(t);
    }

    @Transactional
    public TransferDetail cancel(long id, String reason) {
        StockTransfer t = lock(id);
        if (!manages(t.getFromStore()) && !manages(t.getToStore())) {
            throw ApiException.forbidden("STORE_ACCESS_DENIED", "You are not a manager of either store");
        }
        t.moveTo(TransferStatus.CANCELLED, clock.now());
        t.setClosedReason(blankToNull(reason));
        activity.record(DocType.TRANSFER, t.getId(), "CANCELLED", blankToNull(reason));
        return detail(t);
    }

    /** APPROVED → IN_TRANSIT: stock leaves the source now. Quantities default to what was requested. */
    @Transactional
    public TransferDetail dispatch(long id, List<LineQty> quantities, String note) {
        StockTransfer t = lock(id);
        requireManages(t.getFromStore(), "Only the sending store can dispatch");
        t.moveTo(TransferStatus.IN_TRANSIT, clock.now());
        Map<Long, Integer> qty = quantities(t, quantities, StockTransferLine::getQtyRequested, "DISPATCH_EXCEEDS_REQUESTED",
                "requested");
        List<StockLine> out = new ArrayList<>();
        for (StockTransferLine l : t.getLines()) {
            int q = qty.get(l.getId());
            if (q > 0) out.add(StockLine.remove(l.getVariant().getId(), q));
        }
        if (out.isEmpty()) throw ApiException.badRequest("NOTHING_TO_DISPATCH", "Send at least one unit");
        List<StockMovement> moved = inventory.post(t.getFromStore(), MovementType.TRANSFER_OUT, "TRANSFER", t.getId(), out,
                new InventoryService.Options(false, clock.today()));
        Map<Long, StockTransferLine> byVariant = t.getLines().stream()
                .collect(Collectors.toMap(l -> l.getVariant().getId(), Function.identity()));
        for (StockMovement m : moved) byVariant.get(m.getVariant().getId()).sent(m.getBatch(), -m.getQtyDelta());
        int units = out.stream().mapToInt(s -> -s.qtyDelta()).sum();
        int requested = t.getLines().stream().mapToInt(StockTransferLine::getQtyRequested).sum();
        activity.record(DocType.TRANSFER, t.getId(), "DISPATCHED", units + " of " + requested + " requested units"
                + (blankToNull(note) != null ? ". " + note.trim() : ""));
        return detail(t);
    }

    /**
     * IN_TRANSIT → RECEIVED: count what arrived (default: everything sent). Arrivals fill the
     * transit batches in FEFO order; whatever is missing is recorded as the line's shortfall.
     */
    @Transactional
    public TransferDetail receive(long id, List<LineQty> quantities, String note) {
        StockTransfer t = lock(id);
        requireManages(t.getToStore(), "Only the receiving store can receive");
        t.moveTo(TransferStatus.RECEIVED, clock.now());
        Map<Long, Integer> qty = quantities(t, quantities, StockTransferLine::getQtySent, "RECEIPT_EXCEEDS_SENT", "sent");

        record Arrival(TransferBatch batch, StockTransferLine line, StockLine stock) {}
        List<Arrival> arrivals = new ArrayList<>();
        for (StockTransferLine l : t.getLines()) {
            int left = qty.get(l.getId());
            l.received(left);
            for (TransferBatch b : l.getBatches()) {
                int take = Math.min(left, b.getQtySent());
                left -= take;
                if (take > 0) {
                    arrivals.add(new Arrival(b, l, new StockLine(l.getVariant().getId(), take, null, b.getBatchNo(),
                            b.getExpiryDate(), b.getUnitCost())));
                } else {
                    b.received(null, 0);
                }
            }
        }
        if (!arrivals.isEmpty()) {
            // post() works in variant-id order (stable); sort the same way to pair movements with arrivals.
            arrivals.sort(Comparator.comparingLong(a -> a.stock().variantId()));
            List<StockMovement> moved = inventory.post(t.getToStore(), MovementType.TRANSFER_IN, "TRANSFER", t.getId(),
                    arrivals.stream().map(Arrival::stock).toList());
            for (int i = 0; i < arrivals.size(); i++) {
                arrivals.get(i).batch().received(moved.get(i).getBatch(), arrivals.get(i).stock().qtyDelta());
            }
        }
        int sent = t.getLines().stream().mapToInt(StockTransferLine::getQtySent).sum();
        int got = t.getLines().stream().mapToInt(StockTransferLine::getQtyReceived).sum();
        activity.record(DocType.TRANSFER, t.getId(), "RECEIVED", got + " of " + sent + " units"
                + (got < sent ? ", " + (sent - got) + " short" : "") + (blankToNull(note) != null ? ". " + note.trim() : ""));
        return detail(t);
    }

    @Transactional(readOnly = true)
    public TransferDetail get(long id) {
        StockTransfer t = transfers.findWithLines(id).orElseThrow(() -> ApiException.notFound("Transfer"));
        if (!manages(t.getFromStore()) && !manages(t.getToStore())) {
            throw ApiException.forbidden("STORE_ACCESS_DENIED", "You are not a manager of either store");
        }
        return detail(t);
    }

    /** Transfers into or out of a store, newest first. direction: IN, OUT or null for both. */
    @Transactional(readOnly = true)
    public PageResponse<TransferRow> list(long storeId, String direction, TransferStatus status, int page, int size) {
        access.requireManaged(storeId);
        Hql h = new Hql().param("storeId", storeId).where("t.status = :status", "status", status);
        if ("IN".equals(direction)) h.where("t.toStore.id = :storeId");
        else if ("OUT".equals(direction)) h.where("t.fromStore.id = :storeId");
        else h.where("(t.fromStore.id = :storeId or t.toStore.id = :storeId)");
        String select = """
                select t.id, t.number, t.status, f.id, f.code, f.name, d.id, d.code, d.name,
                       (select count(l) from StockTransferLine l where l.transfer = t),
                       (select coalesce(sum(l.qtyRequested), 0) from StockTransferLine l where l.transfer = t),
                       (select coalesce(sum(l.qtySent), 0) from StockTransferLine l where l.transfer = t),
                       (select coalesce(sum(l.qtyReceived), 0) from StockTransferLine l where l.transfer = t),
                       t.createdAt, u.name
                from StockTransfer t join t.fromStore f join t.toStore d left join AppUser u on u.id = t.createdBy
                """;
        List<TransferRow> items = h.query(em, select + h.clause() + " order by t.createdAt desc, t.id desc", Object[].class)
                .setFirstResult(page * size).setMaxResults(size).getResultList().stream()
                .map(r -> new TransferRow((Long) r[0], (String) r[1], (TransferStatus) r[2],
                        new TransferStore((Long) r[3], (String) r[4], (String) r[5]), new TransferStore((Long) r[6], (String) r[7], (String) r[8]),
                        (Long) r[9], ((Number) r[10]).longValue(), ((Number) r[11]).longValue(), ((Number) r[12]).longValue(),
                        (Instant) r[13], (String) r[14]))
                .toList();
        long total = h.query(em, "select count(t) from StockTransfer t" + h.clause(), Long.class).getSingleResult();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    // ---------------------------------------------------------------- internals

    private StockTransfer lock(long id) {
        return transfers.lock(id).orElseThrow(() -> ApiException.notFound("Transfer"));
    }

    /** Owner, or a manager assigned to this store. */
    private boolean manages(Store store) {
        AuthUser me = CurrentUser.get();
        return me.isOwner() || (me.isManagerOrOwner() && users.isAssignedToStore(me.userId(), store.getId()));
    }

    private void requireManages(Store store, String message) {
        if (!manages(store)) throw ApiException.forbidden("STORE_ACCESS_DENIED", message);
    }

    /** Requested quantities per line id, defaulting to {@code max} for lines not mentioned; each ≤ max. */
    private static Map<Long, Integer> quantities(StockTransfer t, List<LineQty> given,
            Function<StockTransferLine, Integer> max, String code, String word) {
        Map<Long, StockTransferLine> byId = t.getLines().stream()
                .collect(Collectors.toMap(StockTransferLine::getId, Function.identity()));
        Map<Long, Integer> out = new HashMap<>();
        byId.values().forEach(l -> out.put(l.getId(), max.apply(l)));
        for (LineQty q : given == null ? List.<LineQty>of() : given) {
            StockTransferLine l = byId.get(q.lineId());
            if (l == null) throw ApiException.badRequest("LINE_NOT_FOUND", "Line " + q.lineId() + " is not on this transfer");
            if (q.qty() > max.apply(l)) {
                throw ApiException.badRequest(code, "Only " + max.apply(l) + " of " + l.getProductName() + " were " + word)
                        .with("lineId", l.getId());
            }
            out.put(l.getId(), q.qty());
        }
        return out;
    }

    private List<Action> actions(StockTransfer t) {
        boolean src = manages(t.getFromStore()), dst = manages(t.getToStore());
        List<Action> out = new ArrayList<>();
        switch (t.getStatus()) {
            case REQUESTED -> {
                if (src) out.addAll(List.of(Action.APPROVE, Action.REJECT));
                if (src || dst) out.add(Action.CANCEL);
            }
            case APPROVED -> {
                if (src) out.add(Action.DISPATCH);
                if (src || dst) out.add(Action.CANCEL);
            }
            case IN_TRANSIT -> {
                if (dst) out.add(Action.RECEIVE);
            }
            default -> { }
        }
        return out;
    }

    private TransferDetail detail(StockTransfer t) {
        var timeline = activity.timeline(DocType.TRANSFER, t.getId()); // flushes, so version below is current
        List<TransferLineDto> lines = t.getLines().stream().map(l -> new TransferLineDto(l.getId(), l.getLineNo(),
                l.getVariant().getId(), l.getSku(), l.getProductName(), l.getVariantName(), l.getQtyRequested(),
                l.getQtySent(), l.getQtyReceived(),
                t.getStatus() == TransferStatus.RECEIVED ? l.getQtySent() - l.getQtyReceived() : 0,
                l.getBatches().stream().map(b -> new BatchDto(b.getBatchNo(), b.getExpiryDate(), b.getUnitCost(),
                        b.getQtySent(), b.getQtyReceived())).toList())).toList();
        return new TransferDetail(t.getId(), t.getNumber(), t.getStatus(), ref(t.getFromStore()), ref(t.getToStore()),
                t.getNote(), t.getCreatedAt() != null ? t.getCreatedAt() : clock.now(), t.getApprovedAt(),
                t.getDispatchedAt(), t.getReceivedAt(), t.getClosedReason(), t.getVersion(), lines, actions(t), timeline);
    }

    private static TransferStore ref(Store s) {
        return new TransferStore(s.getId(), s.getCode(), s.getName());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
