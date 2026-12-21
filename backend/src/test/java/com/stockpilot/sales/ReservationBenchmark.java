package com.stockpilot.sales;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.inventory.ReservationMode;
import com.stockpilot.sales.SalesDtos.CheckoutRequest;
import com.stockpilot.sales.SalesDtos.LineRequest;
import com.stockpilot.sales.SalesDtos.PaymentRequest;
import com.stockpilot.user.Role;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Not part of the normal build (tag "benchmark"). Run with:
 *   ./mvnw test -Dtest=ReservationBenchmark -Dsurefire.excludedGroups= -Dgroups=benchmark
 * Writes target/reservation-benchmark.md. Numbers go into docs/PERFORMANCE.md.
 */
@Tag("benchmark")
class ReservationBenchmark extends SalesFixtures {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final int CHECKOUTS = 400, THREADS = 32, ROUNDS = 3;

    @Autowired SalesService sales;

    @Test
    void compareStrategies() throws Exception {
        StringBuilder md = new StringBuilder("| Scenario | Strategy | Checkouts/s (median of " + ROUNDS
                + ") | Sold | CONCURRENT_UPDATE | Other errors |\n|---|---|---:|---:|---:|---:|\n");
        for (String scenario : List.of("hot item (1 variant)", "spread (40 variants)")) {
            for (ReservationMode mode : ReservationMode.values()) {
                List<Double> rates = new ArrayList<>();
                Map<String, Integer> last = Map.of();
                for (int round = 0; round < ROUNDS + 1; round++) { // round 0 = warm-up
                    var r = run(scenario.startsWith("hot") ? 1 : 40, mode);
                    if (round > 0) rates.add(r.rate());
                    last = r.counts();
                }
                rates.sort(Double::compare);
                int other = last.entrySet().stream().filter(e -> !e.getKey().equals("OK")
                        && !e.getKey().equals("CONCURRENT_UPDATE")).mapToInt(Map.Entry::getValue).sum();
                md.append("| %s | %s | %.0f | %d | %d | %d |%n".formatted(scenario, mode, rates.get(ROUNDS / 2),
                        last.getOrDefault("OK", 0), last.getOrDefault("CONCURRENT_UPDATE", 0), other));
            }
        }
        System.out.println(md);
        Files.writeString(Path.of("target/reservation-benchmark.md"), md);
    }

    private record Run(double rate, Map<String, Integer> counts) {}

    private Run run(int variants, ReservationMode mode) throws Exception {
        Session owner = register("Bench " + UUID.randomUUID().toString().substring(0, 6));
        long storeId = owner.firstStoreId();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < variants; i++) {
            long v = id(createProduct(owner, "Bench " + i, true, sku("BN")), "$.variants[0].id");
            stock(owner, storeId, v, 10_000, "B", TODAY.plusDays(300));
            ids.add(v);
        }
        AuthUser user = new AuthUser(((Number) owner.read("$.user.id")).longValue(),
                ((Number) owner.read("$.user.organization.id")).longValue(), Role.OWNER);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch go = new CountDownLatch(1);
        Map<String, Integer> counts = new ConcurrentHashMap<>();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < CHECKOUTS; i++) {
            long variant = ids.get(i % ids.size());
            CheckoutRequest req = new CheckoutRequest(null, List.of(new LineRequest(variant, 1, null)),
                    List.of(new PaymentRequest(PaymentMethod.CASH, new BigDecimal("90"), null)));
            futures.add(pool.submit(() -> {
                go.await();
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                        List.of(new SimpleGrantedAuthority("ROLE_OWNER"))));
                TenantContext.set(user.orgId());
                try {
                    sales.checkout(storeId, UUID.randomUUID().toString(), req, mode);
                    counts.merge("OK", 1, Integer::sum);
                } catch (ApiException e) {
                    counts.merge(e.getCode(), 1, Integer::sum);
                } finally {
                    TenantContext.clear();
                    SecurityContextHolder.clearContext();
                }
                return null;
            }));
        }
        long start = System.nanoTime();
        go.countDown();
        for (Future<?> f : futures) f.get();
        double seconds = (System.nanoTime() - start) / 1e9;
        pool.shutdown();
        return new Run(CHECKOUTS / seconds, Map.copyOf(counts));
    }
}
