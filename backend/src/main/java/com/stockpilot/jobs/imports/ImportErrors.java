package com.stockpilot.jobs.imports;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.listener.SkipListener;
import org.springframework.batch.core.scope.context.StepSynchronizationManager;
import org.springframework.batch.infrastructure.item.file.FlatFileParseException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Records every skipped row in import_errors (in the chunk's transaction). The job execution id
 * comes from the step running on this thread, so concurrent imports don't mix their reports.
 */
@Component
public class ImportErrors implements SkipListener<RawRow, ImportRow> {

    private static final Logger log = LoggerFactory.getLogger(ImportErrors.class);

    private final JdbcTemplate jdbc;

    public ImportErrors(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void onSkipInRead(Throwable t) {
        if (t instanceof FlatFileParseException e) record(e.getLineNumber(), null, "Can't read this line: " + e.getInput());
        else record(0, null, t.getMessage());
    }

    @Override
    public void onSkipInProcess(RawRow item, Throwable t) {
        record(item.lineNo(), item.get("sku"), t.getMessage());
    }

    @Override
    public void onSkipInWrite(ImportRow item, Throwable t) {
        record(item.lineNo(), item.sku(), t instanceof ImportRowException ? t.getMessage() : "Could not save: " + t.getMessage());
    }

    private void record(int line, String sku, String message) {
        var ctx = StepSynchronizationManager.getContext();
        if (ctx == null) {
            log.warn("Skipped import line {} outside a step: {}", line, message);
            return;
        }
        String msg = message == null ? "Invalid row" : message.length() > 500 ? message.substring(0, 497) + "..." : message;
        jdbc.update("insert into import_errors (job_execution_id, line_no, sku, message) values (?, ?, ?, ?)",
                ctx.getStepExecution().getJobExecutionId(), line, sku, msg);
    }
}
