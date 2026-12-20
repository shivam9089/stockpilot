package com.stockpilot.jobs;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.web.Nullable;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Starts jobs (in the background) and reads their progress back for the organization that ran them. */
@Service
public class JobRunner {

    public record JobRun(long executionId, String job, String status, @Nullable String summary, Instant createdAt,
            @Nullable Instant startedAt, @Nullable Instant endedAt, long read, long written, long skipped,
            @Nullable String fileName) {}

    private final JobOperator operator;
    private final JobRepository repository;
    private final Map<String, Job> jobs;
    private final JdbcTemplate jdbc;

    public JobRunner(JobOperator operator, JobRepository repository, List<Job> jobs, JdbcTemplate jdbc) {
        this.operator = operator;
        this.repository = repository;
        this.jobs = jobs.stream().collect(java.util.stream.Collectors.toMap(Job::getName, j -> j));
        this.jdbc = jdbc;
    }

    /** @return the execution, or null if this exact run (same identifying parameters) already completed or is running */
    public JobExecution start(String jobName, JobParameters params) {
        Job job = jobs.get(jobName);
        if (job == null) throw ApiException.notFound("Job");
        try {
            return operator.start(job, params);
        } catch (JobInstanceAlreadyCompleteException | JobExecutionAlreadyRunningException e) {
            return null;
        } catch (Exception e) {
            throw new IllegalStateException("Could not start " + jobName, e);
        }
    }

    /** Picks up a failed run where it stopped (the import resumes after its last committed chunk). */
    public JobRun restart(long executionId) {
        JobExecution failed = ownExecution(executionId);
        try {
            return toRun(operator.restart(failed));
        } catch (Exception e) {
            throw ApiException.conflict("CANNOT_RESTART", "This run can't be restarted: " + e.getMessage());
        }
    }

    public JobRun get(long executionId) {
        return toRun(ownExecution(executionId));
    }

    /** Latest runs of one job for the current organization. */
    public List<JobRun> recent(String jobName, int limit) {
        List<Long> ids = jdbc.queryForList("""
                select e.job_execution_id from batch_job_execution e
                join batch_job_instance i on i.job_instance_id = e.job_instance_id
                join batch_job_execution_params p on p.job_execution_id = e.job_execution_id and p.parameter_name = 'orgId'
                where i.job_name = ? and p.parameter_value = ? order by e.job_execution_id desc limit ?
                """, Long.class, jobName, String.valueOf(TenantContext.current()), limit);
        return ids.stream().map(id -> toRun(repository.getJobExecution(id))).toList();
    }

    /** Someone else's run is "not found", like any other org's data. */
    JobExecution ownExecution(long executionId) {
        JobExecution e = repository.getJobExecution(executionId);
        Long org = e == null ? null : e.getJobParameters().getLong("orgId");
        if (org == null || org != TenantContext.current()) throw ApiException.notFound("Job run");
        return e;
    }

    private static JobRun toRun(JobExecution e) {
        long read = 0, written = 0, skipped = 0;
        String summary = e.getExitStatus().getExitDescription();
        for (StepExecution s : e.getStepExecutions()) {
            read += s.getReadCount();
            written += s.getWriteCount();
            skipped += s.getSkipCount();
            if ((summary == null || summary.isBlank()) && s.getExitStatus() != null) summary = s.getExitStatus().getExitDescription();
        }
        if (summary != null && summary.isBlank()) summary = null;
        // A failed run stores its stack trace as the exit description; show the root cause in words.
        if (e.getStatus() == org.springframework.batch.core.BatchStatus.FAILED && summary != null) summary = rootCause(summary);
        if (summary != null && summary.length() > 300) summary = summary.substring(0, 300) + "...";
        return new JobRun(e.getId(), e.getJobInstance().getJobName(), e.getStatus().name(), summary,
                instant(e.getCreateTime()), instant(e.getStartTime()), instant(e.getEndTime()), read, written, skipped,
                e.getJobParameters().getString("fileName"));
    }

    /** "…Caused by: java.lang.IllegalArgumentException: The header must be…" → "The header must be…". */
    static String rootCause(String trace) {
        String line = trace.lines().filter(l -> l.startsWith("Caused by: ")).reduce((a, b) -> b)
                .orElse(trace.lines().findFirst().orElse(trace)).replaceFirst("^Caused by: ", "");
        int colon = line.indexOf(": ");
        return colon > 0 && !line.substring(0, colon).contains(" ") ? line.substring(colon + 2) : line;
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant();
    }
}
