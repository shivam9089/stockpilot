package com.stockpilot.jobs;

import java.time.LocalDate;
import java.time.ZoneId;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Triggers for the nightly jobs. Two guards against running twice: ShedLock (only one instance
 * fires a trigger) and Spring Batch itself (runDate is an identifying parameter, so a second
 * start for the same date finds the job instance already complete or running and does nothing).
 * Times are in app.jobs.zone for every organization for now; per-org schedules can come later.
 */
@Component
public class NightlyJobs {

    private static final Logger log = LoggerFactory.getLogger(NightlyJobs.class);

    private final JobRunner runner;
    private final ZoneId zone;

    public NightlyJobs(JobRunner runner, @Value("${app.jobs.zone:Asia/Kolkata}") String zone) {
        this.runner = runner;
        this.zone = ZoneId.of(zone);
    }

    @Scheduled(cron = "${app.jobs.expiry-cron:0 0 2 * * *}", zone = "${app.jobs.zone:Asia/Kolkata}")
    @SchedulerLock(name = "expiryScan", lockAtLeastFor = "PT5M")
    public void expiryScan() {
        launch(BatchJobs.EXPIRY_SCAN);
    }

    @Scheduled(cron = "${app.jobs.reorder-cron:0 0 3 * * *}", zone = "${app.jobs.zone:Asia/Kolkata}")
    @SchedulerLock(name = "reorder", lockAtLeastFor = "PT5M")
    public void reorder() {
        launch(BatchJobs.REORDER);
    }

    @Scheduled(cron = "${app.jobs.reconcile-cron:0 30 3 * * *}", zone = "${app.jobs.zone:Asia/Kolkata}")
    @SchedulerLock(name = "ledgerReconcile", lockAtLeastFor = "PT5M")
    public void ledgerReconcile() {
        launch(BatchJobs.LEDGER_RECONCILE);
    }

    private void launch(String job) {
        var params = new JobParametersBuilder().addLocalDate("runDate", LocalDate.now(zone)).toJobParameters();
        if (runner.start(job, params) == null) log.info("{} already ran for today", job);
        else log.info("Started {}", job);
    }
}
