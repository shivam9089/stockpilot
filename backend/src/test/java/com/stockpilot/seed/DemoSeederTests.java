package com.stockpilot.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class DemoSeederTests extends IntegrationTest {

    @Autowired DemoSeeder seeder;
    @Autowired JdbcTemplate jdbc;

    @Test
    void seedsABalancedDemoChainAndCanRebuildIt() {
        DemoSeeder.Result first = seeder.seed(25, 7, true, PASSWORD);
        assertThat(first.variants()).isGreaterThanOrEqualTo(25);
        assertThat(first.movements()).isPositive();
        assertThat(seeder.seed(25, 7, false, PASSWORD)).isNull(); // already there, no reset → untouched

        DemoSeeder.Result second = seeder.seed(25, 7, true, PASSWORD);
        assertThat(second.orgId()).isNotEqualTo(first.orgId());
        Integer oldRows = jdbc.queryForObject("select count(*) from products where org_id = ?", Integer.class, first.orgId());
        assertThat(oldRows).isZero();

        Integer unbalanced = jdbc.queryForObject("""
                select count(*) from stock_levels l where l.org_id = ? and l.on_hand <>
                  (select coalesce(sum(m.qty_delta), 0) from stock_movements m
                    where m.store_id = l.store_id and m.variant_id = l.variant_id)
                """, Integer.class, second.orgId());
        assertThat(unbalanced).isZero();

        // A week of backdated sales, oldest first, invoice numbers in time order.
        assertThat(second.orders()).isPositive();
        Integer salesDays = jdbc.queryForObject("""
                select count(distinct (paid_at at time zone 'Asia/Kolkata')::date) from sales_orders where org_id = ?
                """, Integer.class, second.orgId());
        assertThat(salesDays).isBetween(5, 7);
        Integer outOfOrder = jdbc.queryForObject("""
                select count(*) from (select paid_at, lag(paid_at) over (partition by store_id order by invoice_no) as prev
                                      from sales_orders where org_id = ?) t where prev > paid_at
                """, Integer.class, second.orgId());
        assertThat(outOfOrder).isZero();

        // The demo logins work.
        login(DemoSeeder.MANAGER_EMAIL, PASSWORD);
        login(DemoSeeder.CASHIER_EMAIL, PASSWORD);
    }
}
