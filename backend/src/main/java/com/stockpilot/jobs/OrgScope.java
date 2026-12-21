package com.stockpilot.jobs;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Which organizations a nightly job run covers: one (manual run by its owner) or all of them. */
@Component
public class OrgScope {

    private final JdbcTemplate jdbc;

    public OrgScope(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Long> orgs(Long only) {
        if (only != null) return List.of(only);
        return jdbc.queryForList("select id from organizations order by id", Long.class);
    }
}
