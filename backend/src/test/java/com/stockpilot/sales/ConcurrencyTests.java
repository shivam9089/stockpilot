package com.stockpilot.sales;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.inventory.ReservationMode;
import com.stockpilot.sales.SalesDtos.CheckoutRequest;
import com.stockpilot.sales.SalesDtos.LineRequest;
import com.stockpilot.sales.SalesDtos.PaymentRequest;
import com.stockpilot.user.Role;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The centrepiece: many checkouts racing for the same stock must never sell more than exists,
 * whichever reservation strategy is used, and must never deadlock on multi-line bills.
 * Calls go straight to SalesService (so the strategy can be chosen per test) on real threads,
 * each with its own signed-in user and tenant, against the real Postgres container.
 */
class ConcurrencyTests extends SalesFixtures {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired SalesService sales;

    private record Outcome(Map<String, Integer> counts) {
        int of(String key) {
            return counts.getOrDefault(key, 0);
        }
    }

    private static AuthUser authUser(Session s) {
        return new AuthUser(((Number) s.read("$.user.id")).longValue(),
                ((Number) s.read("$.user.organization.id")).longValue(), Role.valueOf(s.read("$.user.role")));
    }

    /** Runs {@code n} copies of {@code work} at once (released together), as {@code user}. Counts results by code. */
    private Outcome race(int n, AuthUser user, java.util.function.IntFunction<Supplier<?>> work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(n, 50));
        CountDownLatch ready = new CountDownLatch(Math.min(n, 50)), go = new CountDownLatch(1);
        Map<String, Integer> counts = new ConcurrentHashMap<>();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                var auth = new UsernamePasswordAuthenticationToken(user, null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + user.role().name())));
                SecurityContextHolder.getContext().setAuthentication(auth);
                TenantContext.set(user.orgId());
                try {
                    work.apply(index).get();
                    counts.merge("OK", 1, Integer::sum);
                } catch (ApiException e) {
                    counts.merge(e.getCode(), 1, Integer::sum);
                } catch (RuntimeException e) {
                    counts.merge("UNEXPECTED:" + e.getClass().getSimpleName() + ":" + e.getMessage(), 1, Integer::sum);
                } finally {
                    TenantContext.clear();
                    SecurityContextHolder.clearContext();
                }
                return null;
            }));
        }
        ready.await(10, TimeUnit.SECONDS);
        go.countDown();
        for (Future<?> f : futures) f.get(120, TimeUnit.SECONDS);
        pool.shutdown();
        return new Outcome(Map.copyOf(counts));
    }

    private static CheckoutRequest buy(BigDecimal price, LineRequest... lines) {
        BigDecimal total = BigDecimal.ZERO;
        for (LineRequest l : lines) total = total.add(price.multiply(BigDecimal.valueOf(l.qty())));
        return new CheckoutRequest(null, List.of(lines),
                List.of(new PaymentRequest(PaymentMethod.CASH, total, null)));
    }

    @ParameterizedTest
    @EnumSource(ReservationMode.class)
    void hundredBuyersForTheLastTenUnits(ReservationMode mode) throws Exception {
        Shop s = shop("Race " + mode);
        stock(s.owner(), s.storeId(), s.variantId(), 10, "LAST", TODAY.plusDays(100));
        AuthUser owner = authUser(s.owner());
        CheckoutRequest one = buy(new BigDecimal("90"), new LineRequest(s.variantId(), 1, null));

        Outcome out = race(100, owner, i -> () -> sales.checkout(s.storeId(), UUID.randomUUID().toString(), one, mode));

        assertThat(out.counts().keySet()).allMatch(k -> !k.startsWith("UNEXPECTED"), "no unexpected errors: " + out);
        int sold = out.of("OK");
        if (mode == ReservationMode.OPTIMISTIC) {
            // Losers of a version race retry a few times and may give up with CONCURRENT_UPDATE even
            // while stock is left: never oversold, but not every unit necessarily sold. (PERFORMANCE.md)
            assertThat(sold).isBetween(1, 10);
            assertThat(out.of("OUT_OF_STOCK") + out.of("CONCURRENT_UPDATE")).isEqualTo(100 - sold);
        } else {
            assertThat(sold).as(out.toString()).isEqualTo(10);
            assertThat(out.of("OUT_OF_STOCK")).isEqualTo(90);
        }
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(10 - sold);
        assertThat(reserved(s.storeId(), s.variantId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sales_orders where store_id = ? and status = 'PAID'",
                Integer.class, s.storeId())).isEqualTo(sold);
        // Gapless: invoices 1..sold, no holes from the 90 rolled-back attempts.
        List<String> numbers = jdbc.queryForList("select invoice_no from sales_orders where store_id = ? order by invoice_no",
                String.class, s.storeId());
        for (int i = 0; i < numbers.size(); i++) assertThat(numbers.get(i)).endsWith("/%05d".formatted(i + 1));
        assertLedgerBalanced(s.storeId());
    }

    @ParameterizedTest
    @EnumSource(ReservationMode.class)
    void multiLineBillsInOppositeOrderDontDeadlock(ReservationMode mode) throws Exception {
        Shop s = shop("Deadlock " + mode);
        stock(s.owner(), s.storeId(), s.variantId(), 1000, "A", TODAY.plusDays(100));
        stock(s.owner(), s.storeId(), s.variant2Id(), 1000, "B", TODAY.plusDays(100));
        AuthUser owner = authUser(s.owner());
        BigDecimal price = new BigDecimal("90");
        CheckoutRequest ab = buy(price, new LineRequest(s.variantId(), 1, null), new LineRequest(s.variant2Id(), 2, null));
        CheckoutRequest ba = buy(price, new LineRequest(s.variant2Id(), 2, null), new LineRequest(s.variantId(), 1, null));

        Outcome out = race(60, owner, i -> () -> sales.checkout(s.storeId(), UUID.randomUUID().toString(),
                i % 2 == 0 ? ab : ba, mode));

        assertThat(out.counts().keySet()).allMatch(k -> !k.startsWith("UNEXPECTED"), "no unexpected errors: " + out);
        if (mode != ReservationMode.OPTIMISTIC) assertThat(out.of("OK")).as(out.toString()).isEqualTo(60);
        int sold = out.of("OK");
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(1000 - sold);
        assertThat(onHand(s.owner(), s.storeId(), s.variant2Id())).isEqualTo(1000 - 2 * sold);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void overHttpWithTheDefaultStrategy() throws Exception {
        Shop s = shop("Race HTTP");
        stock(s.owner(), s.storeId(), s.variantId(), 10, "LAST", TODAY.plusDays(100));
        Object body = sale(List.of(line(s.variantId(), 1)), List.of(cash(90)));
        ExecutorService pool = Executors.newFixedThreadPool(25);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return checkout(s.owner(), s.storeId(), newKey(), body).returnResult(String.class).getStatus().value();
            }));
        }
        go.countDown();
        Map<Integer, Integer> byStatus = new ConcurrentHashMap<>();
        for (Future<Integer> f : results) byStatus.merge(f.get(), 1, Integer::sum);
        pool.shutdown();
        assertThat(byStatus).isEqualTo(Map.of(201, 10, 409, 40));
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isZero();
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void holdsAndSalesTogetherNeverOversell() throws Exception {
        Shop s = shop("Race Holds");
        stock(s.owner(), s.storeId(), s.variantId(), 20, "B", TODAY.plusDays(100));
        AuthUser owner = authUser(s.owner());
        CheckoutRequest sale = buy(new BigDecimal("90"), new LineRequest(s.variantId(), 1, null));
        var hold = new SalesDtos.CreateOrderRequest(null, List.of(new LineRequest(s.variantId(), 1, null)), true);

        Outcome out = race(60, owner, i -> i % 3 == 0
                ? () -> sales.create(s.storeId(), hold)
                : () -> sales.checkout(s.storeId(), UUID.randomUUID().toString(), sale));

        assertThat(out.of("OK")).isEqualTo(20);
        int held = jdbc.queryForObject("select count(*) from sales_orders where store_id = ? and status = 'RESERVED'",
                Integer.class, s.storeId());
        assertThat(reserved(s.storeId(), s.variantId())).isEqualTo(held);
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(held); // the rest were sold
        assertLedgerBalanced(s.storeId());
    }
}
