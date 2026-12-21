package com.stockpilot.user;

import com.stockpilot.auth.RefreshTokenService;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.user.UserDtos.UpdateUserRequest;
import com.stockpilot.user.UserDtos.UserResponse;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final StoreRepository stores;
    private final RefreshTokenService refreshTokens;

    public UserService(UserRepository users, StoreRepository stores, RefreshTokenService refreshTokens) {
        this.users = users;
        this.stores = stores;
        this.refreshTokens = refreshTokens;
    }

    @Transactional(readOnly = true)
    public List<UserResponse> list() {
        return users.findAllByOrderByNameAsc().stream().map(UserResponse::of).toList();
    }

    /**
     * Role or active-flag changes revoke the user's refresh tokens, so they take effect within one
     * access-token lifetime (15 min) instead of whenever the user happens to log out.
     */
    @Transactional
    public UserResponse update(long id, UpdateUserRequest req) {
        AppUser user = users.findWithStoresById(id).orElseThrow(() -> ApiException.notFound("User"));
        boolean self = user.getId() == CurrentUser.get().userId();
        boolean roleChange = req.role() != null && req.role() != user.getRole();
        boolean activeChange = req.active() != null && req.active() != user.isActive();
        if (self && (roleChange || activeChange)) {
            throw ApiException.conflict("CANNOT_CHANGE_SELF", "You can't change your own role or deactivate yourself");
        }
        if (req.name() != null) user.setName(req.name().trim());
        if (roleChange) user.setRole(req.role());
        if (activeChange) user.setActive(req.active());
        if (req.storeIds() != null) user.replaceStores(loadStores(req.storeIds()));
        if (roleChange || activeChange) refreshTokens.revokeAllFor(user);
        return UserResponse.of(user);
    }

    /** Tenant-filtered lookup: an id from another org simply isn't found. */
    public Set<Store> loadStores(Set<Long> ids) {
        List<Store> found = stores.findAllById(ids);
        if (found.size() != ids.size()) throw ApiException.badRequest("STORE_NOT_FOUND", "Unknown store id");
        return new HashSet<>(found);
    }
}
