package com.stockpilot.jobs;

import com.stockpilot.jobs.imports.ImportErrors;
import com.stockpilot.jobs.imports.ImportFormat;
import com.stockpilot.jobs.imports.ImportJobListener;
import com.stockpilot.jobs.imports.ImportRow;
import com.stockpilot.jobs.imports.ImportRowException;
import com.stockpilot.jobs.imports.ImportWriter;
import com.stockpilot.jobs.imports.RawRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongFunction;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.FlatFileParseException;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.infrastructure.item.file.transform.DelimitedLineTokenizer;
import org.springframework.batch.infrastructure.item.file.transform.FieldSet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.batch.autoconfigure.BatchTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The Spring Batch jobs. Runs, parameters, counts and failures live in the BATCH_* tables, which
 * is what makes a failed import restartable and a nightly job run at most once per date.
 * <ul>
 *   <li>Nightly jobs are single tasklet steps looping over organizations. Their step uses a
 *       no-op transaction manager on purpose: each organization's work opens its own transaction
 *       as that tenant (TenantTx), which it couldn't inside a transaction already open as nobody.</li>
 *   <li>The product import is a chunk step (500 rows per transaction) that skips bad rows and
 *       records why (ImportErrors), and resumes from the last committed chunk on restart.</li>
 * </ul>
 */
@Configuration
public class BatchJobs {

    public static final String EXPIRY_SCAN = "expiryScanJob";
    public static final String REORDER = "reorderJob";
    public static final String LEDGER_RECONCILE = "ledgerReconcileJob";
    public static final String PRODUCT_IMPORT = "productImportJob";

    /** Launches run in the background: the API answers at once with the execution id. */
    @Bean
    @BatchTaskExecutor
    TaskExecutor batchTaskExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("batch-");
        executor.setVirtualThreads(true);
        return executor;
    }

    @Bean
    Job expiryScanJob(JobRepository repo, OrgScope orgs, ExpiryScan scan) {
        return nightly(EXPIRY_SCAN, repo, orgs, org -> {
            var r = scan.run(org);
            return new long[] {r.nearExpiry(), r.expired(), r.resolved()};
        }, t -> t[0] + " near expiry, " + t[1] + " expired, " + t[2] + " closed");
    }

    @Bean
    Job reorderJob(JobRepository repo, OrgScope orgs, Reorder reorder) {
        return nightly(REORDER, repo, orgs, org -> {
            var r = reorder.run(org);
            return new long[] {r.purchaseOrders(), r.lines()};
        }, t -> t[0] + " draft purchase orders, " + t[1] + " lines");
    }

    @Bean
    Job ledgerReconcileJob(JobRepository repo, OrgScope orgs, LedgerReconcile reconcile) {
        return nightly(LEDGER_RECONCILE, repo, orgs, org -> new long[] {reconcile.run(org)}, t -> t[0] + " mismatches");
    }

    /** A one-step job that runs {@code perOrg} for one org (orgId parameter) or all, and sums the counts. */
    private static Job nightly(String name, JobRepository repo, OrgScope orgs, LongFunction<long[]> perOrg,
            java.util.function.Function<long[], String> describe) {
        Step step = new StepBuilder(name.replace("Job", ""), repo).tasklet((contribution, chunk) -> {
            Object only = chunk.getStepContext().getJobParameters().get("orgId");
            long[] total = null;
            for (long org : orgs.orgs(only == null ? null : ((Number) only).longValue())) {
                long[] r = perOrg.apply(org);
                if (total == null) total = new long[r.length];
                for (int i = 0; i < r.length; i++) total[i] += r[i];
            }
            contribution.setExitStatus(ExitStatus.COMPLETED.addExitDescription(total == null ? "No organizations" : describe.apply(total)));
            return RepeatStatus.FINISHED;
        }, new ResourcelessTransactionManager()).build();
        return new JobBuilder(name, repo).start(step).build();
    }

    @Bean
    Job productImportJob(JobRepository repo, PlatformTransactionManager tx, FlatFileItemReader<RawRow> importReader,
            ImportWriter writer, ImportErrors errors, ImportJobListener listener) {
        Step step = new StepBuilder("importRows", repo).<RawRow, ImportRow>chunk(500, tx)
                .reader(importReader)
                .processor(ImportFormat::validate)
                .writer(writer)
                .faultTolerant()
                .skip(ImportRowException.class)
                .skip(FlatFileParseException.class)
                .skipLimit(1_000_000)
                .listener(errors)
                .build();
        return new JobBuilder(PRODUCT_IMPORT, repo).listener(listener).start(step).build();
    }

    /** One reader per step execution (the file differs per run). Restart resumes at its saved line count. */
    @Bean
    @StepScope
    FlatFileItemReader<RawRow> importReader(@Value("#{jobParameters['file']}") String file) {
        DelimitedLineTokenizer tokenizer = new DelimitedLineTokenizer();
        tokenizer.setNames(ImportFormat.COLUMNS.toArray(String[]::new));
        tokenizer.setStrict(false); // trailing optional columns may be missing
        return new FlatFileItemReaderBuilder<RawRow>()
                .name("importReader")
                .resource(new FileSystemResource(file))
                .encoding("UTF-8")
                .linesToSkip(1)
                .skippedLinesCallback(BatchJobs::checkHeader)
                .lineMapper((line, lineNo) -> {
                    FieldSet fs = tokenizer.tokenize(line);
                    Map<String, String> fields = new LinkedHashMap<>();
                    for (String c : ImportFormat.COLUMNS) fields.put(c, fs.readString(c));
                    return new RawRow(lineNo, fields);
                })
                .build();
    }

    private static void checkHeader(String header) {
        List<String> got = List.of(header.replace("\uFEFF", "").toLowerCase(Locale.ROOT).split(",", -1)).stream()
                .map(String::trim).toList();
        if (got.size() < 10 || !got.equals(ImportFormat.COLUMNS.subList(0, Math.min(got.size(), ImportFormat.COLUMNS.size())))) {
            throw new IllegalArgumentException("The first line must be the header: " + String.join(",", ImportFormat.COLUMNS));
        }
    }
}
