package com.stockpilot.jobs.imports;

import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.user.Role;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The import runs on a background thread as the person who uploaded the file: their tenant (so
 * Hibernate scopes every query and insert to their org, and it must be set before the chunk
 * transactions open) and their user id (created_by, audit history). Cleans up afterwards; the
 * uploaded file is kept until the import completes, so a failed one can be restarted.
 */
@Component
public class ImportJobListener implements JobExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(ImportJobListener.class);

    @Override
    public void beforeJob(JobExecution job) {
        var p = job.getJobParameters();
        long org = p.getLong("orgId"), user = p.getLong("userId");
        TenantContext.set(org);
        AuthUser who = new AuthUser(user, org, Role.valueOf(p.getString("role")));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(who, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + who.role().name()))));
    }

    @Override
    public void afterJob(JobExecution job) {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        if (job.getStatus() == BatchStatus.COMPLETED) {
            try {
                Files.deleteIfExists(Path.of(job.getJobParameters().getString("file")));
            } catch (IOException e) {
                log.warn("Could not delete import file: {}", e.getMessage());
            }
        }
    }
}
