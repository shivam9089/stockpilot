package com.stockpilot.auth;

import com.stockpilot.auth.AuthDtos.AuthResponse;
import com.stockpilot.auth.AuthDtos.LoginRequest;
import com.stockpilot.auth.AuthDtos.MeResponse;
import com.stockpilot.auth.AuthDtos.RegisterRequest;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.mail.MailAfterCommit;
import com.stockpilot.common.ratelimit.RateLimiter;
import com.stockpilot.common.security.AppProperties;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.security.JwtService;
import com.stockpilot.common.security.TokenHasher;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.org.Organization;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.Role;
import com.stockpilot.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sign-up, login, refresh, logout, password reset. Everything here happens before we know the
 * tenant (or for a brand-new one), so it runs in explicit root transactions via {@link TenantTx}.
 */
@Service
public class AuthService {

    /** Session = access token + raw refresh token (for the cookie). */
    public record Session(AuthResponse body, String refreshToken) {}

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Duration RESET_TTL = Duration.ofHours(1);

    private final TenantTx tx;
    private final UserRepository users;
    private final OrganizationRepository orgs;
    private final StoreRepository stores;
    private final PasswordResetTokenRepository resetTokens;
    private final RefreshTokenService refreshTokens;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private final MeAssembler me;
    private final RateLimiter limiter;
    private final MailAfterCommit mail;
    private final AppProperties props;
    private final String dummyHash;

    public AuthService(TenantTx tx, UserRepository users, OrganizationRepository orgs, StoreRepository stores,
            PasswordResetTokenRepository resetTokens, RefreshTokenService refreshTokens, JwtService jwt,
            PasswordEncoder encoder, MeAssembler me, RateLimiter limiter, MailAfterCommit mail, AppProperties props) {
        this.tx = tx;
        this.users = users;
        this.orgs = orgs;
        this.stores = stores;
        this.resetTokens = resetTokens;
        this.refreshTokens = refreshTokens;
        this.jwt = jwt;
        this.encoder = encoder;
        this.me = me;
        this.limiter = limiter;
        this.mail = mail;
        this.props = props;
        this.dummyHash = encoder.encode("timing-equalizer-not-a-password");
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** Creates organization + owner + first store in one transaction, then signs the owner in. */
    public Session register(RegisterRequest req, String userAgent) {
        String email = normalizeEmail(req.email());
        return tx.root(() -> {
            if (users.emailExistsAnywhere(email)) {
                throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
            }
            Organization org = orgs.save(new Organization(req.organizationName().trim()));
            stores.save(Store.firstStoreOf(org.getId(), req.storeName().trim()));
            AppUser owner = users.save(new AppUser(org.getId(), email, encoder.encode(req.password()),
                    req.name().trim(), Role.OWNER));
            owner.setLastLoginAt(Instant.now());
            return session(owner, refreshTokens.startFamily(owner, userAgent));
        });
    }

    public Session login(LoginRequest req, String ip, String userAgent) {
        String email = normalizeEmail(req.email());
        limiter.check("login:ip:" + ip, props.rateLimit().loginPerIpPerMinute(), MINUTE);
        limiter.check("login:acct:" + email, props.rateLimit().loginPerAccountPerMinute(), MINUTE);
        return tx.root(() -> {
            AppUser user = users.findByEmail(email).orElse(null);
            // Always run bcrypt, so response time doesn't reveal whether the email exists.
            boolean ok = encoder.matches(req.password(), user != null ? user.getPasswordHash() : dummyHash);
            if (user == null || !ok) throw ApiException.unauthorized("INVALID_CREDENTIALS", "Wrong email or password");
            if (!user.isActive()) throw ApiException.forbidden("ACCOUNT_DISABLED", "This account has been deactivated");
            user.setLastLoginAt(Instant.now());
            return session(user, refreshTokens.startFamily(user, userAgent));
        });
    }

    public Session refresh(String rawRefresh, String userAgent) {
        if (rawRefresh == null || rawRefresh.isBlank()) {
            throw ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in again");
        }
        // Failures are returned, not thrown, inside the transaction so a family revocation commits.
        RefreshResult result = tx.root(() -> switch (refreshTokens.rotate(rawRefresh, userAgent)) {
            case RefreshTokenService.Ok ok ->
                    new RefreshResult(session(ok.rotation().user(), ok.rotation().rawToken()), null);
            case RefreshTokenService.Failed failed -> new RefreshResult(null, failed.error());
        });
        if (result.error() != null) throw result.error();
        return result.session();
    }

    private record RefreshResult(Session session, ApiException error) {}

    public void logout(String rawRefresh) {
        if (rawRefresh == null || rawRefresh.isBlank()) return;
        tx.rootRun(() -> refreshTokens.revokeFamilyOf(rawRefresh));
    }

    @Transactional(readOnly = true)
    public MeResponse me() {
        AppUser user = users.findWithStoresById(CurrentUser.get().userId())
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHENTICATED", "Sign in first"));
        return me.of(user);
    }

    /** Always "accepted", whether or not the email exists (no account enumeration). */
    public void forgotPassword(String rawEmail, String ip) {
        limiter.check("forgot:ip:" + ip, props.rateLimit().forgotPerIpPerMinute(), MINUTE);
        String email = normalizeEmail(rawEmail);
        tx.rootRun(() -> users.findByEmail(email).filter(AppUser::isActive).ifPresent(user -> {
            Instant now = Instant.now();
            resetTokens.invalidateAllForUser(user.getId(), now);
            String raw = TokenHasher.newToken();
            resetTokens.save(new PasswordResetToken(user, TokenHasher.hash(raw), now.plus(RESET_TTL)));
            mail.send(user.getEmail(), "Reset your StockPilot password", """
                    Hi %s,

                    Someone asked to reset your StockPilot password. If it was you, open this link within an hour:

                    %s/reset-password#token=%s

                    If it wasn't you, ignore this email: your password stays the same.
                    """.formatted(user.getName(), props.webUrl(), raw));
        }));
    }

    /** Sets the new password and signs out every device. */
    public void resetPassword(String rawToken, String newPassword) {
        tx.rootRun(() -> {
            Instant now = Instant.now();
            PasswordResetToken token = resetTokens.findForUpdate(TokenHasher.hash(rawToken))
                    .filter(t -> t.isUsable(now))
                    .orElseThrow(() -> ApiException.badRequest("RESET_INVALID", "This reset link is invalid or expired"));
            AppUser user = token.getUser();
            token.markUsed(now);
            user.setPasswordHash(encoder.encode(newPassword));
            refreshTokens.revokeAllFor(user);
        });
    }

    /** Access token + response body for a freshly authenticated user. Call inside a transaction. */
    public Session session(AppUser user, String rawRefresh) {
        return new Session(new AuthResponse(jwt.issue(user), jwt.accessTtlSeconds(), me.of(user)), rawRefresh);
    }
}
