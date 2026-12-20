package com.stockpilot.store;

import com.stockpilot.store.StoreDtos.CreateStoreRequest;
import com.stockpilot.store.StoreDtos.StoreResponse;
import com.stockpilot.store.StoreDtos.UpdateStoreRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/stores")
public class StoreController {

    private final StoreService service;

    public StoreController(StoreService service) {
        this.service = service;
    }

    @GetMapping
    public List<StoreResponse> list() {
        return service.listVisible();
    }

    @GetMapping("/directory")
    @PreAuthorize("hasAnyRole('OWNER','MANAGER')")
    public List<StoreDtos.StoreDirectoryEntry> directory() {
        return service.directory();
    }

    @GetMapping("/{id}")
    public StoreResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    public StoreResponse create(@Valid @RequestBody CreateStoreRequest req) {
        return service.create(req);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('OWNER')")
    public StoreResponse update(@PathVariable long id, @Valid @RequestBody UpdateStoreRequest req) {
        return service.update(id, req);
    }
}
