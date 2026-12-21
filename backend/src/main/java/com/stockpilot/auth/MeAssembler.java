package com.stockpilot.auth;

import com.stockpilot.auth.AuthDtos.MeOrg;
import com.stockpilot.auth.AuthDtos.MeResponse;
import com.stockpilot.auth.AuthDtos.MeStore;
import com.stockpilot.org.Organization;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.Role;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/** Builds the "who am I" payload. Must run inside a transaction (reads lazy collections). */
@Component
public class MeAssembler {

    private final OrganizationRepository orgs;
    private final StoreRepository stores;

    public MeAssembler(OrganizationRepository orgs, StoreRepository stores) {
        this.orgs = orgs;
        this.stores = stores;
    }

    public MeResponse of(AppUser user) {
        Organization org = orgs.getReferenceById(user.getOrgId());
        // Owners work in every active store. Filter by org explicitly: this also runs in root
        // transactions (login, refresh), where the tenant filter is off.
        List<Store> visible = user.getRole() == Role.OWNER
                ? stores.findAllByOrgIdOrderByNameAsc(user.getOrgId())
                : user.getStores().stream().sorted(Comparator.comparing(Store::getName)).toList();
        List<MeStore> list = visible.stream().filter(Store::isActive)
                .map(s -> new MeStore(s.getId(), s.getCode(), s.getName(), s.getType())).toList();
        return new MeResponse(user.getId(), user.getName(), user.getEmail(), user.getRole(),
                new MeOrg(org.getId(), org.getName(), org.getTimezone()), list);
    }
}
