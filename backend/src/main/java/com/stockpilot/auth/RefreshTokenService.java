package com.stockpilot.auth;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.AppProperties;
import com.stockpilot.common.security.TokenHasher;
import com.stockpilot.user.AppUser;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Refresh tokens rotate on every use. Presenting an already-rotated token means it was copied
 * (or a client bug): the whole family (that login) is revoked. Exception: a second request within
 * the grace window, which is two tabs racing, gets REFRESH_RACE and simply retries.
 * Callers run inside a root transaction.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    public record Rotation(AppUser user, String rawToken) {}

    /** Result of a refresh attempt; failures are returned so the revocation commits before we throw. */
    public sealed interface Outcome permits Ok, Failed {}

    public record Ok(Rotation rotation) implements Outcome {}

    public record Failed(ApiException error) implements Outcome {}

    private final RefreshTokenRepository repo;
    private final Duration ttl;
    private final Duration grace;

    public RefreshTokenService(RefreshTokenRepository repo, AppProperties props) {
        this.repo = repo;
        this.ttl = props.jwt().refreshTtl();
        this.grace = props.jwt().refreshGrace();
    }

    public String issue(AppUser user, UUID familyId, String userAgent) {
        String raw = TokenHasher.newToken();
        repo.save(new RefreshToken(user, TokenHasher.hash(raw), familyId, Instant.now().plus(ttl), userAgent));
        return raw;
    }

    public String startFamily(AppUser user, String userAgent) {
        return issue(user, UUID.randomUUID(), userAgent);
    }

    public Outcome rotate(String raw, String userAgent) {
        Instant now = Instant.now();
        RefreshToken token = repo.findForUpdate(TokenHasher.hash(raw)).orElse(null);
        if (token == null) return failed("REFRESH_INVALID");
        if (token.getRevokedAt() != null) {
            if (token.getReplacedAt() != null && token.getReplacedAt().plus(grace).isAfter(now)) {
                return new Failed(ApiException.conflict("REFRESH_RACE", "Session was just refreshed; retry"));
            }
            if (token.getReplacedAt() != null) {
                log.warn("Refresh token reuse detected for user {}: revoking family {}",
                        token.getUser().getId(), token.getFamilyId());
                repo.revokeFamily(token.getFamilyId(), now);
            }
            return failed("REFRESH_INVALID");
        }
        if (token.getExpiresAt().isBefore(now)) return failed("REFRESH_INVALID");
        AppUser user = token.getUser();
        if (!user.isActive()) {
            repo.revokeFamily(token.getFamilyId(), now);
            return failed("REFRESH_INVALID");
        }
        token.rotate(now);
        return new Ok(new Rotation(user, issue(user, token.getFamilyId(), userAgent)));
    }

    public void revokeFamilyOf(String raw) {
        repo.findForUpdate(TokenHasher.hash(raw)).ifPresent(t -> repo.revokeFamily(t.getFamilyId(), Instant.now()));
    }

    public void revokeAllFor(AppUser user) {
        repo.revokeAllForUser(user.getId(), Instant.now());
    }

    private static Failed failed(String code) {
        return new Failed(ApiException.unauthorized(code, "Session expired, please sign in again"));
    }
}
