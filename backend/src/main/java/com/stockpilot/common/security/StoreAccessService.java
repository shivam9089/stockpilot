package com.stockpilot.common.security;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Second layer of authorization after the role: may this user touch this store?
 * Owners: any store in their org. Managers/cashiers: only stores they're assigned to.
 * Other orgs' stores are invisible thanks to the tenant filter, so they come back 404.
 */
@Service
public class StoreAccessService {

    private final StoreRepository stores;
    private final UserRepository users;

    public StoreAccessService(StoreRepository stores, UserRepository users) {
        this.stores = stores;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public Store require(long storeId) {
        AuthUser me = CurrentUser.get();
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Store"));
        if (!me.isOwner() && !users.isAssignedToStore(me.userId(), storeId)) {
            throw ApiException.forbidden("STORE_ACCESS_DENIED", "You are not assigned to this store");
        }
        return store;
    }

    /** Owners, or managers assigned to this store: purchasing, transfers, stock adjustments. */
    @Transactional(readOnly = true)
    public Store requireManaged(long storeId) {
        Store store = require(storeId);
        if (!CurrentUser.get().isManagerOrOwner()) {
            throw ApiException.forbidden("MANAGER_REQUIRED", "Only a manager or owner can do this");
        }
        return store;
    }
}
