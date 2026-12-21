package com.stockpilot.sales;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.common.activity.ActivityLog;
import com.stockpilot.common.activity.DocType;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.persistence.ConcurrencyRetry;
import com.stockpilot.common.persistence.DocumentNumbers;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.inventory.InventoryService;
import com.stockpilot.inventory.InventoryService.Options;
import com.stockpilot.inventory.InventoryService.StockLine;
import com.stockpilot.inventory.MovementType;
import com.stockpilot.inventory.ReservationMode;
import com.stockpilot.inventory.StockMovement;
import com.stockpilot.inventory.StockReservations;
import com.stockpilot.inventory.StockReservations.Need;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.sales.SalesDtos.CheckoutRequest;
import com.stockpilot.sales.SalesDtos.CreateOrderRequest;
import com.stockpilot.sales.SalesDtos.CustomerRequest;
import com.stockpilot.sales.SalesDtos.LineRequest;
import com.stockpilot.sales.SalesDtos.OrderDetail;
import com.stockpilot.sales.SalesDtos.PaymentRequest;
import com.stockpilot.sales.SalesDtos.ReturnLineRequest;
import com.stockpilot.sales.SalesDtos.ReturnRequest;
import com.stockpilot.store.Store;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Point of sale. Each public method runs its own transaction(s) through {@link TransactionTemplate}
 * rather than {@code @Transactional}, because two things have to happen <em>outside</em> the
 * transaction:
 * <ul>
 *   <li>{@link ConcurrencyRetry} re-runs the whole transaction when an optimistic reservation loses
 *       a race (a failed transaction can only be repeated, not resumed);</li>
 *   <li>checkout idempotency: when a duplicate request trips the unique (store, key) index, its
 *       transaction is dead, so the stored order is looked up in a fresh one and replayed.</li>
 * </ul>
 * Lock order is always: the order row → stock rows by variant id → the invoice counter. Every path
 * takes them in that order, so they can't deadlock with each other.
 */
@Service
public class SalesService {

    public record Result(OrderDetail order, boolean replayed) {}

    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private final StoreAccessService access;
    private final SalesOrderRepository orders;
    private final SalesReturnRepository returns;
    private final ProductVariantRepository variants;
    private final StockReservations reservations;
    private final InventoryService inventory;
    private final DocumentNumbers numbers;
    private final OrganizationRepository orgs;
    private final OrderViews views;
    private final ActivityLog activity;
    private final OrgClock clock;
    private final ConcurrencyRetry retry;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final Counter salesPaid;
    private final DistributionSummary saleValue;

    public SalesService(StoreAccessService access, SalesOrderRepository orders, SalesReturnRepository returns,
            ProductVariantRepository variants, StockReservations reservations, InventoryService inventory,
            DocumentNumbers numbers, OrganizationRepository orgs, OrderViews views, ActivityLog activity, OrgClock clock,
            ConcurrencyRetry retry, PlatformTransactionManager txManager, MeterRegistry meters) {
        this.salesPaid = meters.counter("stockpilot.sales.paid");
        this.saleValue = DistributionSummary.builder("stockpilot.sales.value").baseUnit("inr")
                .description("Grand total of paid bills").register(meters);
        this.access = access;
        this.orders = orders;
        this.returns = returns;
        this.variants = variants;
        this.reservations = reservations;
        this.inventory = inventory;
        this.numbers = numbers;
        this.orgs = orgs;
        this.views = views;
        this.activity = activity;
        this.clock = clock;
        this.retry = retry;
        this.tx = new TransactionTemplate(txManager);
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
    }

    // ---------------------------------------------------------------- checkout

    public Result checkout(long storeId, String idempotencyKey, CheckoutRequest req) {
        return checkout(storeId, idempotencyKey, req, reservations.defaultMode());
    }

    /**
     * Create + reserve + pay in one transaction. Same key and same body → the first order, unchanged
     * (a double-click or a network retry never charges twice); same key, different body → 422.
     */
    public Result checkout(long storeId, String idempotencyKey, CheckoutRequest req, ReservationMode mode) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED",
                    "Send an Idempotency-Key header (8-64 letters, digits, - or _), new for each sale");
        }
        String hash = RequestHash.of(storeId, req);
        Optional<Result> earlier = readTx.execute(s -> replay(storeId, idempotencyKey, hash));
        if (earlier.isPresent()) return earlier.get();
        try {
            Result done = retry.run(() -> tx.execute(s -> {
                Store store = sellingStore(storeId);
                SalesOrder order = new SalesOrder(store, idempotencyKey, hash);
                // Insert first: a concurrent duplicate now blocks on the unique index until we
                // commit, then fails and replays our result instead of selling twice.
                orders.saveAndFlush(order);
                fill(order, store, req.customer(), req.lines());
                reserve(order, store, mode);
                pay(order, store, req.payments());
                log(order, "SOLD", "Counter sale, invoice " + order.getInvoiceNo() + ", " + order.getGrandTotal());
                return new Result(views.detail(order), false);
            }));
            paid(done.order());
            return done;
        } catch (DataIntegrityViolationException e) {
            if (!String.valueOf(e.getMostSpecificCause().getMessage()).contains("uq_sales_orders_idempotency")) throw e;
            return readTx.execute(s -> replay(storeId, idempotencyKey, hash)).orElseThrow(() -> e);
        }
    }

    private Optional<Result> replay(long storeId, String key, String hash) {
        access.require(storeId);
        return orders.findByStoreIdAndIdempotencyKey(storeId, key).map(o -> {
            if (!hash.equals(o.getRequestHash())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_CONFLICT",
                        "This Idempotency-Key was already used for a different sale");
            }
            return new Result(views.detail(o), true);
        });
    }

    // ---------------------------------------------------------------- step by step (held bills)

    /** A bill to finish later. hold=true reserves its stock now; the reservation lapses after a while. */
    public OrderDetail create(long storeId, CreateOrderRequest req) {
        boolean hold = Boolean.TRUE.equals(req.hold());
        return retry.run(() -> tx.execute(s -> {
            Store store = sellingStore(storeId);
            SalesOrder order = orders.save(new SalesOrder(store, null, null));
            fill(order, store, req.customer(), req.lines());
            log(order, "CREATED", ActivityLog.count(order.getLines().size(), "line") + ", " + order.getGrandTotal());
            if (hold) {
                reserve(order, store, reservations.defaultMode());
                log(order, "HELD", "Stock set aside");
            }
            return views.detail(order);
        }));
    }

    public OrderDetail reserve(long orderId) {
        return retry.run(() -> tx.execute(s -> {
            SalesOrder order = lockForChange(orderId);
            reserve(order, order.getStore(), reservations.defaultMode());
            log(order, "HELD", "Stock set aside");
            return views.detail(order);
        }));
    }

    public OrderDetail pay(long orderId, List<PaymentRequest> payments) {
        OrderDetail done = retry.run(() -> tx.execute(s -> {
            SalesOrder order = lockForChange(orderId);
            if (order.getStatus() == OrderStatus.DRAFT) reserve(order, order.getStore(), reservations.defaultMode());
            pay(order, order.getStore(), payments);
            log(order, "PAID", "Invoice " + order.getInvoiceNo() + ", " + order.getGrandTotal());
            return views.detail(order);
        }));
        paid(done);
        return done;
    }

    /** Counted after commit, so retried or rolled-back attempts don't inflate orders/min. */
    private void paid(OrderDetail order) {
        salesPaid.increment();
        saleValue.record(order.grandTotal().doubleValue());
    }

    /**
     * Unpaid: releases any reservation. Paid (managers only, nothing returned yet): every unit goes
     * back into the batch it came from and every payment is refunded.
     */
    public OrderDetail cancel(long orderId, String reason) {
        return retry.run(() -> tx.execute(s -> {
            SalesOrder order = lockForChange(orderId);
            Store store = order.getStore();
            Instant now = clock.now();
            switch (order.getStatus()) {
                case DRAFT -> order.moveTo(OrderStatus.CANCELLED, now);
                case RESERVED -> {
                    reservations.release(store, needs(order));
                    order.moveTo(OrderStatus.CANCELLED, now);
                }
                case PAID -> {
                    requireManager("Only a manager can cancel a paid bill");
                    order.moveTo(OrderStatus.CANCELLED, now);
                    List<StockLine> back = new ArrayList<>();
                    for (SalesOrderLine line : order.getLines()) {
                        for (LineAllocation a : line.getAllocations()) {
                            back.add(StockLine.restock(line.getVariant().getId(), a.getBatch().getId(), a.getReturnable()));
                            a.addReturned(a.getReturnable());
                        }
                        line.addReturned(line.getReturnable(), line.getLineTotal().subtract(line.getRefundedAmount()));
                    }
                    inventory.post(store, MovementType.RETURN, "SALE_CANCEL", order.getId(), back);
                    Long by = userId();
                    for (Payment p : List.copyOf(order.getPayments())) {
                        if (p.getKind() == Payment.Kind.PAYMENT) {
                            order.recordPayment(new Payment(Payment.Kind.REFUND, p.getMethod(), p.getAmount(), null, by));
                        }
                    }
                    order.addRefund(order.getGrandTotal());
                }
                default -> order.moveTo(OrderStatus.CANCELLED, now); // throws INVALID_STATE_TRANSITION
            }
            order.setCancelReason(blankToNull(reason));
            log(order, "CANCELLED", (order.getInvoiceNo() != null ? "Restocked and refunded " + order.getGrandTotal() : "")
                    + (blankToNull(reason) != null ? (order.getInvoiceNo() != null ? ". " : "") + reason.trim() : ""));
            return views.detail(order);
        }));
    }

    // ---------------------------------------------------------------- returns

    /**
     * Same day: anyone who can sell. Later: managers. Units go back into the batches the sale took
     * them from (latest expiry first), the refund is pro rata to what the customer paid for the line.
     */
    public OrderDetail createReturn(long orderId, ReturnRequest req) {
        return retry.run(() -> tx.execute(s -> {
            SalesOrder order = lockForChange(orderId);
            if (!order.getStatus().canMoveTo(OrderStatus.RETURNED)) {
                throw ApiException.conflict("INVALID_STATE_TRANSITION", "Only paid bills can take returns")
                        .with("status", order.getStatus().name());
            }
            if (!clock.dateOf(order.getPaidAt()).equals(clock.today())) {
                requireManager("Returns after the day of sale need a manager");
            }
            Map<Long, SalesOrderLine> byId = order.getLines().stream()
                    .collect(Collectors.toMap(SalesOrderLine::getId, Function.identity()));
            SalesReturn ret = new SalesReturn(order, blankToNull(req.reason()), req.refundMethod());
            List<StockLine> back = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (ReturnLineRequest r : req.lines()) {
                SalesOrderLine line = byId.get(r.lineId());
                if (line == null) throw ApiException.badRequest("LINE_NOT_FOUND", "Line " + r.lineId() + " is not on this bill");
                if (!seen.add(r.lineId())) throw ApiException.badRequest("DUPLICATE_LINE", "Each line may appear once");
                if (r.qty() > line.getReturnable()) {
                    throw ApiException.badRequest("RETURN_EXCEEDS_SOLD", "Only " + line.getReturnable() + " of "
                            + line.getProductName() + " can still be returned").with("lineId", line.getId());
                }
                BigDecimal amount = Gst.refund(line.getLineTotal(), line.getQty(), line.getQtyReturned(),
                        line.getRefundedAmount(), r.qty());
                line.addReturned(r.qty(), amount);
                ret.addLine(line, r.qty(), amount);
                int left = r.qty();
                for (LineAllocation a : line.getAllocations().reversed()) { // FEFO took earliest first; return latest first
                    int take = Math.min(left, a.getReturnable());
                    if (take == 0) continue;
                    a.addReturned(take);
                    back.add(StockLine.restock(line.getVariant().getId(), a.getBatch().getId(), take));
                    left -= take;
                    if (left == 0) break;
                }
            }
            returns.save(ret);
            inventory.post(order.getStore(), MovementType.RETURN, "SALES_RETURN", ret.getId(), back);
            if (ret.getRefundTotal().signum() > 0) {
                order.recordPayment(new Payment(Payment.Kind.REFUND, req.refundMethod(), ret.getRefundTotal(), null, userId()));
            }
            order.addRefund(ret.getRefundTotal());
            boolean all = order.getLines().stream().allMatch(l -> l.getReturnable() == 0);
            order.moveTo(all ? OrderStatus.RETURNED : OrderStatus.PARTIALLY_RETURNED, clock.now());
            int units = req.lines().stream().mapToInt(ReturnLineRequest::qty).sum();
            log(order, "RETURNED", ActivityLog.count(units, "unit") + ", refund " + ret.getRefundTotal() + " by " + req.refundMethod()
                    + (ret.getReason() != null ? ". " + ret.getReason() : ""));
            return views.detail(order);
        }));
    }

    // ---------------------------------------------------------------- reservation expiry

    /** Called by the sweep, in the order's tenant. False if it was paid or cancelled meanwhile. */
    public boolean expireReservation(long orderId, Instant reservedBefore) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            SalesOrder order = orders.lock(orderId).orElse(null);
            if (order == null || order.getStatus() != OrderStatus.RESERVED || order.getReservedAt().isAfter(reservedBefore)) {
                return false;
            }
            reservations.release(order.getStore(), needs(order));
            order.moveTo(OrderStatus.CANCELLED, clock.now());
            order.setCancelReason("Reservation expired");
            log(order, "EXPIRED", "Held longer than " + views.reservationTtl().toMinutes() + " minutes; stock released");
            return true;
        }));
    }

    // ---------------------------------------------------------------- internals

    private Store sellingStore(long storeId) {
        Store store = access.require(storeId);
        if (!store.isActive()) throw ApiException.conflict("STORE_INACTIVE", "This store is deactivated");
        return store;
    }

    private SalesOrder lockForChange(long orderId) {
        SalesOrder order = orders.lock(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        access.require(order.getStore().getId());
        return order;
    }

    /** Lines priced from the catalog right now; tax split decided by where the supply goes. */
    private void fill(SalesOrder order, Store store, CustomerRequest customer, List<LineRequest> lines) {
        Set<Long> ids = new HashSet<>();
        for (LineRequest l : lines) {
            if (!ids.add(l.variantId())) {
                throw ApiException.badRequest("DUPLICATE_LINE", "Each item may appear once: change its quantity instead");
            }
        }
        Map<Long, ProductVariant> byId = variants.findAllWithProduct(ids).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        for (Long id : ids) {
            ProductVariant v = byId.get(id);
            if (v == null) throw ApiException.badRequest("VARIANT_NOT_FOUND", "Unknown product variant " + id);
            if (!v.isActive() || !v.getProduct().isActive()) {
                throw ApiException.conflict("VARIANT_INACTIVE", v.displayName() + " is no longer sold").with("variantId", id);
            }
        }
        String storeState = Gst.stateOf(store.getGstin() != null ? store.getGstin()
                : orgs.findById(store.getOrgId()).map(o -> o.getGstin()).orElse(null));
        String gstin = customer == null ? null : blankToNull(customer.gstin());
        String placeOfSupply = gstin != null ? Gst.stateOf(gstin) : storeState;
        boolean interstate = storeState != null && placeOfSupply != null && !storeState.equals(placeOfSupply);
        order.setCustomer(customer == null ? null : blankToNull(customer.name()),
                customer == null ? null : blankToNull(customer.phone()), gstin, placeOfSupply, interstate);

        List<Gst.LineTax> taxes = new ArrayList<>();
        for (LineRequest l : lines) {
            ProductVariant v = byId.get(l.variantId());
            BigDecimal gross = v.getSellPrice().multiply(BigDecimal.valueOf(l.qty()));
            BigDecimal discount = l.discount() == null ? BigDecimal.ZERO : l.discount();
            if (discount.compareTo(gross) > 0) {
                throw ApiException.badRequest("DISCOUNT_TOO_HIGH", "Discount on " + v.displayName()
                        + " is more than the line's value").with("variantId", v.getId());
            }
            Gst.LineTax tax = Gst.line(new Gst.LineInput(v.getSellPrice(), l.qty(), discount,
                    v.getProduct().getGstRate()), interstate);
            taxes.add(tax);
            order.addLine(new SalesOrderLine(v, l.qty(), tax));
        }
        order.setTotals(Gst.totals(taxes));
    }

    private void reserve(SalesOrder order, Store store, ReservationMode mode) {
        order.moveTo(OrderStatus.RESERVED, clock.now()); // checks the transition before touching stock
        reservations.reserve(store, needs(order), mode, clock.today());
    }

    /** RESERVED → PAID: take the money, turn the reservation into SALE movements, number the invoice. */
    private void pay(SalesOrder order, Store store, List<PaymentRequest> payments) {
        order.moveTo(OrderStatus.PAID, clock.now());
        BigDecimal total = order.getGrandTotal();
        BigDecimal sum = Gst.money(BigDecimal.ZERO), nonCash = Gst.money(BigDecimal.ZERO);
        for (PaymentRequest p : payments) {
            sum = sum.add(Gst.money(p.amount()));
            if (p.method() != PaymentMethod.CASH) nonCash = nonCash.add(Gst.money(p.amount()));
        }
        if (sum.compareTo(total) < 0) {
            throw ApiException.badRequest("PAYMENT_SHORT", "Payments cover " + sum + " of " + total)
                    .with("due", total.subtract(sum));
        }
        if (nonCash.compareTo(total) > 0) {
            throw ApiException.badRequest("PAYMENT_EXCEEDS_TOTAL", "Card and UPI payments can't be more than the bill");
        }
        BigDecimal change = sum.subtract(total); // ≤ the cash handed over, because non-cash ≤ total

        List<StockLine> out = order.getLines().stream()
                .map(l -> StockLine.remove(l.getVariant().getId(), l.getQty())).toList();
        List<StockMovement> moved = inventory.post(store, MovementType.SALE, "SALE", order.getId(), out,
                Options.sale(clock.today()));
        Map<Long, SalesOrderLine> lineByVariant = new HashMap<>();
        order.getLines().forEach(l -> lineByVariant.put(l.getVariant().getId(), l));
        for (StockMovement m : moved) lineByVariant.get(m.getVariant().getId()).allocate(m.getBatch(), -m.getQtyDelta());

        Long by = userId();
        BigDecimal cashKept = sum.subtract(nonCash).subtract(change);
        for (PaymentRequest p : payments) {
            if (p.method() != PaymentMethod.CASH) {
                order.recordPayment(new Payment(Payment.Kind.PAYMENT, p.method(), Gst.money(p.amount()),
                        blankToNull(p.reference()), by));
            }
        }
        if (cashKept.signum() > 0) order.recordPayment(new Payment(Payment.Kind.PAYMENT, PaymentMethod.CASH, cashKept, null, by));
        // Last, so the counter row (one per store) is locked for as short a time as possible.
        order.settle(numbers.next(store, DocumentNumbers.Kind.INVOICE, clock.today()), sum, change);
    }

    private void log(SalesOrder order, String action, String detail) {
        activity.record(DocType.SALE, order.getId(), action, detail == null || detail.isBlank() ? null : detail);
    }

    private static List<Need> needs(SalesOrder order) {
        return order.getLines().stream().map(l -> new Need(l.getVariant().getId(), l.getQty())).toList();
    }

    private static void requireManager(String message) {
        if (!CurrentUser.get().isManagerOrOwner()) throw ApiException.forbidden("MANAGER_REQUIRED", message);
    }

    private static Long userId() {
        AuthUser u = CurrentUser.orNull();
        return u == null ? null : u.userId();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
