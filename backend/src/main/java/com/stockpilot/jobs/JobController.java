package com.stockpilot.jobs;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.jobs.JobRunner.JobRun;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Owners can run a nightly job now, for their organization only, and watch it. */
@RestController
@RequestMapping("/api/v1/jobs")
@PreAuthorize("hasRole('OWNER')")
public class JobController {

    private static final Map<String, String> RUNNABLE = Map.of(
            "expiry-scan", BatchJobs.EXPIRY_SCAN, "reorder", BatchJobs.REORDER, "ledger-reconcile", BatchJobs.LEDGER_RECONCILE);

    private final JobRunner runner;

    public JobController(JobRunner runner) {
        this.runner = runner;
    }

    @Operation(summary = "Run expiry-scan, reorder or ledger-reconcile now for your organization")
    @PostMapping("/{name}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobRun run(@PathVariable String name) {
        String job = RUNNABLE.get(name);
        if (job == null) throw ApiException.notFound("Job");
        var params = new JobParametersBuilder()
                .addLong("orgId", CurrentUser.get().orgId())
                .addString("runId", UUID.randomUUID().toString()) // manual runs are always new instances
                .toJobParameters();
        return runner.get(runner.start(job, params).getId());
    }

    @GetMapping("/{name}/runs")
    public List<JobRun> runs(@PathVariable String name) {
        String job = RUNNABLE.get(name);
        if (job == null) throw ApiException.notFound("Job");
        return runner.recent(job, 10);
    }

    @GetMapping("/executions/{id}")
    public JobRun get(@PathVariable long id) {
        return runner.get(id);
    }
}
