package com.stockpilot.invite;

import com.stockpilot.auth.AuthDtos.AcceptInviteRequest;
import com.stockpilot.auth.AuthService;
import com.stockpilot.auth.RefreshTokenService;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.mail.MailAfterCommit;
import com.stockpilot.common.security.AppProperties;
import com.stockpilot.common.security.TokenHasher;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.invite.InviteDtos.CreateInviteRequest;
import com.stockpilot.invite.InviteDtos.InvitePreview;
import com.stockpilot.invite.InviteDtos.InviteResponse;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.Role;
import com.stockpilot.user.UserDtos.StoreRef;
import com.stockpilot.user.UserRepository;
import com.stockpilot.user.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InviteService {

    private static final Duration TTL = Duration.ofDays(7);

    private final InviteRepository invites;
    private final UserRepository users;
    private final UserService userService;
    private final OrganizationRepository orgs;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder encoder;
    private final MailAfterCommit mail;
    private final TenantTx tx;
    private final AuthService auth;
    private final AppProperties props;

    public InviteService(InviteRepository invites, UserRepository users, UserService userService,
            OrganizationRepository orgs, RefreshTokenService refreshTokens, PasswordEncoder encoder,
            MailAfterCommit mail, TenantTx tx, AuthService auth, AppProperties props) {
        this.invites = invites;
        this.users = users;
        this.userService = userService;
        this.orgs = orgs;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.mail = mail;
        this.tx = tx;
        this.auth = auth;
        this.props = props;
    }

    /** Owner-only (checked in the controller). Re-inviting an email replaces its pending invite. */
    @Transactional
    public InviteResponse create(CreateInviteRequest req) {
        if (req.role() == Role.OWNER) throw ApiException.badRequest("VALIDATION_FAILED", "Invite managers or cashiers only");
        String email = AuthService.normalizeEmail(req.email());
        if (users.emailExistsAnywhere(email)) {
            throw ApiException.conflict("EMAIL_TAKEN", "Someone with this email already has a StockPilot account");
        }
        Set<Store> stores = userService.loadStores(req.storeIds());
        Instant now = Instant.now();
        invites.revokePendingFor(email, now);
        String raw = TokenHasher.newToken();
        Invite invite = invites.save(new Invite(email, req.role(), TokenHasher.hash(raw), now.plus(TTL), stores));
        String orgName = orgs.getReferenceById(invite.getOrgId()).getName();
        mail.send(email, "You're invited to " + orgName + " on StockPilot", """
                Hi,

                You've been invited to join %s on StockPilot as a %s.

                Accept the invite (valid for 7 days):
                %s/accept-invite#token=%s
                """.formatted(orgName, req.role().name().toLowerCase(), props.webUrl(), raw));
        return toResponse(invite);
    }

    @Transactional(readOnly = true)
    public List<InviteResponse> listPending() {
        return invites.findPending(Instant.now()).stream().map(InviteService::toResponse).toList();
    }

    @Transactional
    public void revoke(long id) {
        invites.findById(id).orElseThrow(() -> ApiException.notFound("Invite")).revoke(Instant.now());
    }

    public InvitePreview preview(String rawToken) {
        return tx.root(() -> {
            Invite invite = invites.findByTokenHash(TokenHasher.hash(rawToken))
                    .filter(i -> i.isPending(Instant.now()))
                    .orElseThrow(InviteService::invalid);
            return new InvitePreview(orgs.getReferenceById(invite.getOrgId()).getName(), invite.getEmail(),
                    invite.getRole());
        });
    }

    /** Creates the account in the inviting org with the invited role/stores, and signs it in. */
    public AuthService.Session accept(AcceptInviteRequest req, String userAgent) {
        return tx.root(() -> {
            Instant now = Instant.now();
            Invite invite = invites.findForUpdate(TokenHasher.hash(req.token()))
                    .filter(i -> i.isPending(now))
                    .orElseThrow(InviteService::invalid);
            if (users.emailExistsAnywhere(invite.getEmail())) {
                throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
            }
            AppUser user = new AppUser(invite.getOrgId(), invite.getEmail(), encoder.encode(req.password()),
                    req.name().trim(), invite.getRole());
            user.replaceStores(invite.getStores());
            user.setLastLoginAt(now);
            users.save(user);
            invite.accept(now);
            return auth.session(user, refreshTokens.startFamily(user, userAgent));
        });
    }

    private static ApiException invalid() {
        return ApiException.badRequest("INVITE_INVALID", "This invite link is invalid, used or expired");
    }

    private static InviteResponse toResponse(Invite i) {
        List<StoreRef> stores = i.getStores().stream()
                .sorted(Comparator.comparing(Store::getName)).map(StoreRef::of).toList();
        return new InviteResponse(i.getId(), i.getEmail(), i.getRole(), i.getExpiresAt(), stores);
    }
}
