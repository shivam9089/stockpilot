package com.stockpilot.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;

class ProductImportTests extends IntegrationTest {

    private static final String HEADER = "sku,product,variant,brand,category,gst_rate,hsn,mrp,sell_price,cost_price,barcode,"
            + "reorder_level,reorder_qty,tracks_expiry,unit\n";

    private String upload(Session s, String csv) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "products.csv";
            }
        });
        return http.post().uri("/api/v1/imports/products").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken())
                .contentType(MediaType.MULTIPART_FORM_DATA).body(form).exchange()
                .expectStatus().isAccepted().expectBody(String.class).returnResult().getResponseBody();
    }

    private String waitFor(Session s, long id) {
        await().atMost(Duration.ofSeconds(30)).until(() -> !List.of("STARTING", "STARTED")
                .contains(JsonPath.<String>read(body(get(s, "/api/v1/imports/products/" + id), 200), "$.status")));
        return body(get(s, "/api/v1/imports/products/" + id), 200);
    }

    @Test
    void goodRowsAreImportedBadOnesSkippedWithAReport() {
        Session owner = register("Imp One");
        String taken = sku("TAKEN");
        createProduct(owner, "Imp One Existing", false, taken);
        String a = sku("IA"), b = sku("IB"), c = sku("IC");
        String csv = HEADER
                + a + ",Imp Cough Syrup,100 ml,Acme,Syrups,12,3004,120,110,70,,10,40,true,BTL\n"
                + b + ",Imp Cough Syrup,200 ml,Acme,Syrups,12,3004,220,200,130,8901234567890,5,20,true,BTL\n"
                + "x,Bad Sku Row,1,,,5,,10,9,5,,,,,\n"                                   // line 4: sku too short
                + c + ",Imp Bandage,Pack of 10,,First aid,5,3005,50,60,30,,,,false,\n"     // line 5: price above MRP
                + taken + ",Imp Duplicate,1,,,5,,10,9,5,,,,,\n"                         // line 6: SKU exists
                + sku("ID") + ",\"Imp Antiseptic, liquid\",500 ml,,First aid,18,3808,300,280,190,,,,no,\n";
        String started = upload(owner, csv);
        assertThat(JsonPath.<String>read(started, "$.fileName")).isEqualTo("products.csv");
        long id = id(started, "$.executionId");
        String done = waitFor(owner, id);
        assertThat(JsonPath.<String>read(done, "$.status")).isEqualTo("COMPLETED");
        assertThat(JsonPath.<Integer>read(done, "$.written")).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(done, "$.skipped")).isEqualTo(3);

        String errors = body(get(owner, "/api/v1/imports/products/" + id + "/errors"), 200);
        assertThat(JsonPath.<List<Integer>>read(errors, "$[*].lineNo")).containsExactly(4, 5, 6);
        assertThat(JsonPath.<String>read(errors, "$[1].message")).isEqualTo("sell_price can't be above mrp");
        assertThat(JsonPath.<String>read(errors, "$[2].message")).contains("already exists");
        String report = body(get(owner, "/api/v1/imports/products/" + id + "/errors.csv"), 200);
        assertThat(report).startsWith("line,sku,error\n4,x,");

        // Two rows became two variants of one product, with its category created on the way.
        String products = body(get(owner, "/api/v1/products?q=cough"), 200);
        assertThat(JsonPath.<Integer>read(products, "$.totalElements")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(products, "$.items[0].variantCount")).isEqualTo(2);
        assertThat(JsonPath.<String>read(products, "$.items[0].category.name")).isEqualTo("Syrups");
        assertThat(JsonPath.<Integer>read(body(get(owner, "/api/v1/products?q=antiseptic"), 200), "$.totalElements")).isEqualTo(1);
        assertThat(JsonPath.<List<Integer>>read(body(get(owner, "/api/v1/imports/products"), 200), "$[*].executionId"))
                .contains((int) id);
        // Another org can't see this import.
        get(register("Imp One B"), "/api/v1/imports/products/" + id).expectStatus().isNotFound();
    }

    @Test
    void aWrongHeaderFailsTheRunWhichCanBeRestartedOnceTheFileIsFixed() throws Exception {
        Session owner = register("Imp Two");
        String s = sku("RS");
        long id = id(upload(owner, "code,name\n" + s + ",Imp Restart Gel,30 g,,,12,,80,75,40,,,,,\n"), "$.executionId");
        String failed = waitFor(owner, id);
        assertThat(JsonPath.<String>read(failed, "$.status")).isEqualTo("FAILED");
        assertThat(JsonPath.<String>read(failed, "$.summary")).contains("The first line must be the header");

        // The uploaded file is kept for failed runs. Fix it in place, then restart the same run.
        String file = jdbc.queryForObject("select parameter_value from batch_job_execution_params "
                + "where job_execution_id = ? and parameter_name = 'file'", String.class, id);
        Files.writeString(Path.of(file), HEADER + s + ",Imp Restart Gel,30 g,,,12,,80,75,40,,,,,\n");
        long restarted = id(body(post(owner, "/api/v1/imports/products/" + id + "/restart", java.util.Map.of()), 200), "$.executionId");
        assertThat(JsonPath.<String>read(waitFor(owner, restarted), "$.status")).isEqualTo("COMPLETED");
        assertThat(JsonPath.<Integer>read(body(get(owner, "/api/v1/products?q=restart"), 200), "$.totalElements")).isEqualTo(1);
        assertThat(Files.exists(Path.of(file))).isFalse(); // cleaned up after success

        Session cashier = inviteAndAccept(owner, "CASHIER", owner.firstStoreId());
        get(cashier, "/api/v1/imports/products").expectStatus().isForbidden();
    }
}
