package com.stockpilot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

class AuthFlowTests extends IntegrationTest {

    @Test
    void registerCreatesOwnerWithFirstStoreAndSignsIn() {
        Session owner = register("Acme Pharma");
        assertThat(owner.<String>read("$.user.role")).isEqualTo("OWNER");
        assertThat(owner.<String>read("$.user.organization.name")).isEqualTo("Acme Pharma");
        assertThat(owner.<String>read("$.user.stores[0].code")).isEqualTo("MAIN");
        assertThat(owner.refreshCookie()).startsWith("sp_refresh=");

        get(owner, "/api/v1/auth/me").expectStatus().isOk()
                .expectBody().jsonPath("$.email").isEqualTo(owner.email());
    }

    @Test
    void refreshCookieIsHttpOnlyAndPathScoped() {
        var result = http.post().uri("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("organizationName", "Cookie Co", "storeName", "Main", "name", "O",
                        "email", uniqueEmail("cookie"), "password", PASSWORD))
                .exchange().expectStatus().isCreated().expectBody(String.class).returnResult();
        String header = result.getResponseHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(header).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/api/v1/auth");
        assertThat(result.getResponseBody()).doesNotContain(header.split(";")[0].substring("sp_refresh=".length()));
    }

    @Test
    void duplicateEmailIsRejected() {
        Session owner = register("Dup Co");
        http.post().uri("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("organizationName", "Other", "storeName", "Main", "name", "X",
                        "email", owner.email().toUpperCase(), "password", PASSWORD))
                .exchange().expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("EMAIL_TAKEN");
    }

    @Test
    void loginChecksPassword() {
        Session owner = register("Login Co");
        http.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", owner.email(), "password", "wrong-password"))
                .exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_CREDENTIALS");
        http.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", "nobody-" + owner.email(), "password", PASSWORD))
                .exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_CREDENTIALS");
        assertThat(login(owner.email(), PASSWORD).accessToken()).isNotBlank();
    }

    @Test
    void protectedEndpointsNeedAValidToken() {
        http.get().uri("/api/v1/auth/me").exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHENTICATED");
        http.get().uri("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt").exchange()
                .expectStatus().isUnauthorized().expectBody().jsonPath("$.code").isEqualTo("TOKEN_INVALID");
    }

    @Test
    void refreshRotatesTokenAndDetectsReuse() {
        Session owner = register("Rotate Co");
        String c1 = owner.refreshCookie();

        var r2 = refresh(c1).expectStatus().isOk().expectBody(String.class).returnResult();
        String c2 = refreshCookie(r2);
        assertThat(c2).isNotEqualTo(c1);
        String c3 = refreshCookie(refresh(c2).expectStatus().isOk().expectBody(String.class).returnResult());

        // c1 was already rotated: replaying it means theft, so the whole login (family) dies.
        refresh(c1).expectStatus().isUnauthorized().expectBody().jsonPath("$.code").isEqualTo("REFRESH_INVALID");
        refresh(c3).expectStatus().isUnauthorized();
    }

    @Test
    void refreshAcceptsAnExpiredAccessTokenHeader() {
        Session owner = register("Header Co");
        http.post().uri("/api/v1/auth/refresh").header(HttpHeaders.COOKIE, owner.refreshCookie())
                .header(HttpHeaders.AUTHORIZATION, "Bearer expired.or.garbage").exchange().expectStatus().isOk();
    }

    @Test
    void logoutRevokesTheSession() {
        Session owner = register("Logout Co");
        http.post().uri("/api/v1/auth/logout").header(HttpHeaders.COOKIE, owner.refreshCookie()).exchange()
                .expectStatus().isNoContent().expectHeader().value(HttpHeaders.SET_COOKIE, v -> assertThat(v).contains("Max-Age=0"));
        refresh(owner.refreshCookie()).expectStatus().isUnauthorized();
    }

    @Test
    void forgotAndResetPassword() {
        Session owner = register("Reset Co");
        http.post().uri("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", owner.email())).exchange().expectStatus().isAccepted();
        String token = mail.lastTokenFor(owner.email());

        http.post().uri("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("token", token, "password", "N3w-password!")).exchange().expectStatus().isNoContent();

        // Old sessions are signed out, old password stops working, link can't be reused.
        refresh(owner.refreshCookie()).expectStatus().isUnauthorized();
        http.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", owner.email(), "password", PASSWORD)).exchange().expectStatus().isUnauthorized();
        login(owner.email(), "N3w-password!");
        http.post().uri("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("token", token, "password", "Another-1!")).exchange().expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("RESET_INVALID");
    }

    @Test
    void forgotPasswordDoesNotRevealUnknownEmails() {
        String email = uniqueEmail("ghost");
        http.post().uri("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email)).exchange().expectStatus().isAccepted();
        assertThat(mail.to(email)).isEmpty();
    }

    @Test
    void validationErrorsNameTheFields() {
        http.post().uri("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("organizationName", "", "storeName", "S", "name", "N", "email", "not-an-email",
                        "password", "short"))
                .exchange().expectStatus().isBadRequest().expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.fields.email").exists()
                .jsonPath("$.fields.password").exists()
                .jsonPath("$.fields.organizationName").exists();
    }
}
