package com.stockpilot.sales;

import com.stockpilot.common.activity.ActivityLog;
import com.stockpilot.common.activity.DocType;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.persistence.Hql;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.common.web.PageResponse;
import com.stockpilot.sales.SalesDtos.AllocationDto;
import com.stockpilot.sales.SalesDtos.OrderDetail;
import com.stockpilot.sales.SalesDtos.OrderLineDto;
import com.stockpilot.sales.SalesDtos.OrderRow;
import com.stockpilot.sales.SalesDtos.PaymentDto;
import com.stockpilot.sales.SalesDtos.ReturnDto;
import com.stockpilot.sales.SalesDtos.ReturnLineDto;
import com.stockpilot.sales.SalesDtos.SalesSummary;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of sales: order detail (also returned by every write), the order list, the day's takings. */
@Service
public class OrderViews {

    @PersistenceContext
    private EntityManager em;

    private final SalesOrderRepository orders;
    private final SalesReturnRepository returns;
    private final UserRepository users;
    private final StoreAccessService access;
    private final OrgClock clock;
    private final ActivityLog activity;
    private final Duration reservationTtl;

    public OrderViews(SalesOrderRepository orders, SalesReturnRepository returns, UserRepository users,
            StoreAccessService access, OrgClock clock, ActivityLog activity, @Value("${app.sales.reservation-ttl:15m}") Duration reservationTtl) {
        this.orders = orders;
        this.returns = returns;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.activity = activity;
        this.reservationTtl = reservationTtl;
    }

    public Duration reservationTtl() {
        return reservationTtl;
    }

    @Transactional(readOnly = true)
    public OrderDetail get(long orderId) {
        SalesOrder order = orders.findWithLines(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        access.require(order.getStore().getId());
        return detail(order);
    }

    /** Must be called inside a transaction (lines, allocations and batches load lazily, in batches). */
    OrderDetail detail(SalesOrder o) {
        var timeline = activity.timeline(DocType.SALE, o.getId()); // flushes first, so the version is current
        List<SalesReturn> rets = o.getId() == null ? List.of() : returns.findByOrderIdOrderByIdAsc(o.getId());
        Set<Long> userIds = new HashSet<>();
        if (o.getCreatedBy() != null) userIds.add(o.getCreatedBy());
        Map<Long, String> names = userIds.isEmpty() ? Map.of()
                : users.findAllById(userIds).stream().collect(Collectors.toMap(AppUser::getId, AppUser::getName));
        List<OrderLineDto> lines = o.getLines().stream().map(l -> new OrderLineDto(l.getId(), l.getLineNo(),
                l.getVariant().getId(), l.getSku(), l.getProductName(), l.getVariantName(), l.getHsnCode(), l.getQty(),
                l.getQtyReturned(), l.getMrp(), l.getUnitPrice(), l.getDiscount(), l.getGstRate(), l.getTaxableValue(),
                l.getCgst(), l.getSgst(), l.getIgst(), l.getLineTotal(), l.getRefundedAmount(),
                l.getAllocations().stream().map(a -> new AllocationDto(a.getBatch().getId(), a.getBatch().getBatchNo(),
                        a.getBatch().getExpiryDate(), a.getQty(), a.getQtyReturned())).toList())).toList();
        List<PaymentDto> payments = o.getPayments().stream().map(p -> new PaymentDto(p.getId(), p.getKind(),
                p.getMethod(), p.getAmount(), p.getReference(), p.getCreatedAt())).toList();
        List<ReturnDto> returnDtos = rets.stream().map(r -> new ReturnDto(r.getId(), r.getCreatedAt(), r.getReason(),
                r.getRefundMethod(), r.getRefundTotal(), r.getLines().stream()
                        .map(rl -> new ReturnLineDto(rl.getOrderLine().getId(), rl.getQty(), rl.getAmount())).toList()))
                .toList();
        Instant reservedUntil = o.getStatus() == OrderStatus.RESERVED ? o.getReservedAt().plus(reservationTtl) : null;
        return new OrderDetail(o.getId(), o.getStore().getId(), o.getStore().getName(), o.getStatus(), o.getInvoiceNo(),
                o.getCustomerName(), o.getCustomerPhone(), o.getCustomerGstin(), o.getPlaceOfSupply(), o.isInterstate(),
                o.getSubtotal(), o.getDiscountTotal(), o.getCgstTotal(), o.getSgstTotal(), o.getIgstTotal(),
                o.getTaxTotal(), o.getItemsTotal(), o.getRoundOff(), o.getGrandTotal(), o.getAmountTendered(),
                o.getChangeDue(), o.getRefundedTotal(), o.getCreatedAt() != null ? o.getCreatedAt() : clock.now(),
                o.getReservedAt(), reservedUntil, o.getPaidAt(), o.getCancelledAt(), o.getCancelReason(),
                names.get(o.getCreatedBy()), o.getVersion(), lines, payments, returnDtos, timeline);
    }

    /** Newest first. q matches invoice number, customer name or phone. Days are the org's calendar days. */
    @Transactional(readOnly = true)
    public PageResponse<OrderRow> list(long storeId, OrderStatus status, String q, LocalDate from, LocalDate to,
            int page, int size) {
        access.require(storeId);
        ZoneId zone = clock.zone();
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase().replace("%", "") + "%";
        Hql h = new Hql().where("o.store.id = :storeId").param("storeId", storeId)
                .where("o.status = :status", "status", status)
                .where("(lower(o.invoiceNo) like :q or lower(o.customerName) like :q or o.customerPhone like :q)", "q", like)
                .where("o.createdAt >= :from", "from", from == null ? null : from.atStartOfDay(zone).toInstant())
                .where("o.createdAt < :to", "to", to == null ? null : to.plusDays(1).atStartOfDay(zone).toInstant());
        String select = """
                select o.id, o.invoiceNo, o.status, o.customerName, o.customerPhone,
                       (select count(l) from SalesOrderLine l where l.order = o),
                       o.grandTotal, o.refundedTotal, o.createdAt, o.paidAt, u.name
                from SalesOrder o left join AppUser u on u.id = o.createdBy
                """;
        List<OrderRow> items = h.query(em, select + h.clause() + " order by o.createdAt desc, o.id desc", Object[].class)
                .setFirstResult(page * size).setMaxResults(size).getResultList().stream()
                .map(r -> new OrderRow((Long) r[0], (String) r[1], (OrderStatus) r[2], (String) r[3], (String) r[4],
                        (Long) r[5], (BigDecimal) r[6], (BigDecimal) r[7], (Instant) r[8], (Instant) r[9], (String) r[10]))
                .toList();
        long total = h.query(em, "select count(o) from SalesOrder o" + h.clause(), Long.class).getSingleResult();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    /** Money in and out of one store on one day, by method: the cash-up at closing time. */
    @Transactional(readOnly = true)
    public SalesSummary summary(long storeId, LocalDate day) {
        access.require(storeId);
        LocalDate d = day != null ? day : clock.today();
        ZoneId zone = clock.zone();
        Instant from = d.atStartOfDay(zone).toInstant(), to = d.plusDays(1).atStartOfDay(zone).toInstant();
        List<Object[]> rows = em.createQuery("""
                        select p.kind, p.method, sum(p.amount) from Payment p join p.order o
                        where o.store.id = :s and p.createdAt >= :from and p.createdAt < :to group by p.kind, p.method
                        """, Object[].class)
                .setParameter("s", storeId).setParameter("from", from).setParameter("to", to).getResultList();
        BigDecimal gross = BigDecimal.ZERO, refunds = BigDecimal.ZERO;
        Map<PaymentMethod, BigDecimal> net = new java.util.EnumMap<>(PaymentMethod.class);
        for (Object[] r : rows) {
            BigDecimal amt = (BigDecimal) r[2];
            boolean refund = r[0] == Payment.Kind.REFUND;
            if (refund) refunds = refunds.add(amt);
            else gross = gross.add(amt);
            net.merge((PaymentMethod) r[1], refund ? amt.negate() : amt, BigDecimal::add);
        }
        long paid = em.createQuery("select count(o) from SalesOrder o where o.store.id = :s and o.paidAt >= :from "
                        + "and o.paidAt < :to", Long.class)
                .setParameter("s", storeId).setParameter("from", from).setParameter("to", to).getSingleResult();
        long held = em.createQuery("select count(o) from SalesOrder o where o.store.id = :s and o.status = :st", Long.class)
                .setParameter("s", storeId).setParameter("st", OrderStatus.RESERVED).getSingleResult();
        return new SalesSummary(d, paid, gross, refunds, gross.subtract(refunds),
                net.getOrDefault(PaymentMethod.CASH, BigDecimal.ZERO), net.getOrDefault(PaymentMethod.UPI, BigDecimal.ZERO),
                net.getOrDefault(PaymentMethod.CARD, BigDecimal.ZERO), held);
    }
}
