package com.stockpilot.common;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.error.GlobalExceptionHandler;
import com.stockpilot.common.web.RequestIdFilter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Slice test: security is auto-configured with defaults, so act as a signed-in user. */
@WithMockUser
@WebMvcTest(controllers = ErrorHandlingTests.ProbeController.class)
@Import({GlobalExceptionHandler.class, RequestIdFilter.class, ErrorHandlingTests.ProbeController.class})
class ErrorHandlingTests {

    @RestController
    static class ProbeController {
        record Body(@NotBlank String name) {}

        @GetMapping("/probe/conflict")
        void conflict() {
            throw ApiException.conflict("OUT_OF_STOCK", "Only 2 left");
        }

        @GetMapping("/probe/boom")
        void boom() {
            throw new IllegalStateException("secret internals");
        }

        @PostMapping("/probe/validate")
        void validate(@Valid @RequestBody Body body) {}
    }

    @Autowired MockMvc mvc;

    @Test
    void apiExceptionBecomesProblemDetail() throws Exception {
        mvc.perform(get("/probe/conflict").header("X-Request-Id", "abc-123"))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-Request-Id", "abc-123"))
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
                .andExpect(jsonPath("$.detail").value("Only 2 left"))
                .andExpect(jsonPath("$.requestId").value("abc-123"));
    }

    @Test
    void unexpectedErrorHidesDetails() throws Exception {
        mvc.perform(get("/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("Something went wrong"));
    }

    @Test
    void validationErrorsListFields() throws Exception {
        mvc.perform(post("/probe/validate").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fields.name").exists());
    }

    @Test
    void unsafeRequestIdIsReplaced() throws Exception {
        mvc.perform(get("/probe/conflict").header("X-Request-Id", "bad id\nwith newline"))
                .andExpect(header().string("X-Request-Id", org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")));
    }

    @Test
    void unknownRouteHasCode() throws Exception {
        mvc.perform(get("/probe/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
