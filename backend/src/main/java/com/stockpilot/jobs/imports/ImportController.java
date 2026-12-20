package com.stockpilot.jobs.imports;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.jobs.BatchJobs;
import com.stockpilot.jobs.JobRunner;
import com.stockpilot.jobs.JobRunner.JobRun;
import io.swagger.v3.oas.annotations.Operation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** CSV product import: upload starts a background job; poll its status, download the error report. */
@RestController
@RequestMapping("/api/v1/imports/products")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
public class ImportController {

    public record ImportError(int lineNo, String sku, String message) {}

    private final JobRunner runner;
    private final JdbcTemplate jdbc;
    private final Path dir;

    public ImportController(JobRunner runner, JdbcTemplate jdbc,
            @Value("${app.imports.dir:${java.io.tmpdir}/stockpilot-imports}") String dir) {
        this.runner = runner;
        this.jdbc = jdbc;
        this.dir = Path.of(dir);
    }

    @Operation(summary = "Upload a products CSV (header: " + "sku,product,variant,brand,category,gst_rate,hsn,mrp,sell_price,"
            + "cost_price,barcode,reorder_level,reorder_qty,tracks_expiry,unit)")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobRun upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) throw ApiException.badRequest("EMPTY_FILE", "The file is empty");
        String name = file.getOriginalFilename() == null ? "products.csv" : Path.of(file.getOriginalFilename()).getFileName().toString();
        if (!name.toLowerCase().endsWith(".csv")) throw ApiException.badRequest("NOT_CSV", "Upload a .csv file");
        Files.createDirectories(dir);
        Path saved = dir.resolve(UUID.randomUUID() + ".csv");
        file.transferTo(saved);
        AuthUser me = CurrentUser.get();
        var params = new JobParametersBuilder()
                .addString("file", saved.toAbsolutePath().toString())
                .addString("fileName", name, false)
                .addLong("orgId", me.orgId())
                .addLong("userId", me.userId(), false)
                .addString("role", me.role().name(), false)
                .toJobParameters();
        return runner.get(runner.start(BatchJobs.PRODUCT_IMPORT, params).getId());
    }

    @GetMapping
    public List<JobRun> recent() {
        return runner.recent(BatchJobs.PRODUCT_IMPORT, 10);
    }

    @GetMapping("/{executionId}")
    public JobRun status(@PathVariable long executionId) {
        return runner.get(executionId);
    }

    @GetMapping("/{executionId}/errors")
    public List<ImportError> errors(@PathVariable long executionId) {
        runner.get(executionId); // ownership check
        return jdbc.query("select line_no, sku, message from import_errors where job_execution_id = ? order by line_no limit 1000",
                (rs, i) -> new ImportError(rs.getInt(1), rs.getString(2), rs.getString(3)), executionId);
    }

    @GetMapping(value = "/{executionId}/errors.csv", produces = "text/csv")
    public ResponseEntity<byte[]> errorsCsv(@PathVariable long executionId) {
        runner.get(executionId);
        StringBuilder csv = new StringBuilder("line,sku,error\n");
        jdbc.query("select line_no, sku, message from import_errors where job_execution_id = ? order by line_no",
                rs -> { csv.append(rs.getInt(1)).append(',').append(cell(rs.getString(2))).append(',').append(cell(rs.getString(3))).append('\n'); },
                executionId);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("import-" + executionId + "-errors.csv").build().toString())
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Operation(summary = "Restart a failed import from its last committed chunk")
    @PostMapping("/{executionId}/restart")
    public JobRun restart(@PathVariable long executionId) {
        return runner.restart(executionId);
    }

    /** CSV-escape, and defuse spreadsheet formulas (=, +, -, @ at the start of a cell). */
    private static String cell(String v) {
        if (v == null) return "";
        String s = v.matches("^[=+\\-@].*") ? "'" + v : v;
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
