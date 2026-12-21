package com.stockpilot.common.security;

import com.stockpilot.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/** 401/403 raised inside the security filter chain, written as the same Problem Details shape. */
final class SecurityProblemHandlers {

    private SecurityProblemHandlers() {}

    static AuthenticationEntryPoint entryPoint() {
        return (request, response, ex) -> {
            boolean badToken = ex instanceof InvalidBearerTokenException;
            String detail = badToken ? "Access token is invalid or expired" : "Sign in first";
            response.setHeader("WWW-Authenticate", badToken ? "Bearer error=\"invalid_token\"" : "Bearer");
            write(response, 401, "Unauthorized", badToken ? "TOKEN_INVALID" : "UNAUTHENTICATED", detail);
        };
    }

    static AccessDeniedHandler accessDenied() {
        return (request, response, ex) ->
                write(response, 403, "Forbidden", "FORBIDDEN", "You don't have permission to do this");
    }

    // Messages are constants and requestId is [A-Za-z0-9._-], so no JSON escaping is needed.
    private static void write(HttpServletResponse response, int status, String title, String code, String detail)
            throws IOException {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\",\"requestId\":"
                + (requestId == null ? "null" : "\"" + requestId + "\"") + "}");
    }
}
