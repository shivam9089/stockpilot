package com.stockpilot.store;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.store.StoreDtos.CreateStoreRequest;
import com.stockpilot.store.StoreDtos.StoreResponse;
import com.stockpilot.store.StoreDtos.UpdateStoreRequest;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoreService {

    private final StoreRepository stores;
    private final StoreAccessService access;

    public StoreService(StoreRepository stores, StoreAccessService access) {
        this.stores = stores;
        this.access = access;
    }

    /** Owners see every store; everyone else sees the stores they're assigned to. */
    @Transactional(readOnly = true)
    public List<StoreResponse> listVisible() {
        AuthUser me = CurrentUser.get();
        List<Store> list = me.isOwner() ? stores.findAllByOrderByNameAsc() : stores.findAssignedTo(me.userId());
        return list.stream().map(StoreResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public List<StoreDtos.StoreDirectoryEntry> directory() {
        return stores.findAllByOrderByNameAsc().stream().filter(Store::isActive)
                .map(s -> new StoreDtos.StoreDirectoryEntry(s.getId(), s.getCode(), s.getName(), s.getType())).toList();
    }

    @Transactional(readOnly = true)
    public StoreResponse get(long id) {
        return StoreResponse.of(access.require(id));
    }

    @Transactional
    public StoreResponse create(CreateStoreRequest req) {
        String code = req.code().toUpperCase(Locale.ROOT);
        if (stores.existsByCode(code)) throw ApiException.conflict("STORE_CODE_TAKEN", "Store code already in use");
        Store store = new Store(code, req.name().trim(), req.type());
        store.setAddress(req.address());
        store.setGstin(req.gstin());
        return StoreResponse.of(stores.save(store));
    }

    @Transactional
    public StoreResponse update(long id, UpdateStoreRequest req) {
        Store store = stores.findById(id).orElseThrow(() -> ApiException.notFound("Store"));
        if (req.name() != null) store.setName(req.name().trim());
        if (req.type() != null) store.setType(req.type());
        if (req.address() != null) store.setAddress(req.address());
        if (req.gstin() != null) store.setGstin(req.gstin());
        if (req.active() != null) store.setActive(req.active());
        return StoreResponse.of(store);
    }
}
