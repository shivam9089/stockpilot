package com.stockpilot.catalog;

import com.stockpilot.auth.AuthService;
import com.stockpilot.catalog.CatalogDtos.CreateSupplierRequest;
import com.stockpilot.catalog.CatalogDtos.SupplierResponse;
import com.stockpilot.catalog.CatalogDtos.UpdateSupplierRequest;
import com.stockpilot.common.error.ApiException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupplierService {

    private final SupplierRepository suppliers;
    private final CatalogMapper mapper;

    public SupplierService(SupplierRepository suppliers, CatalogMapper mapper) {
        this.suppliers = suppliers;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<SupplierResponse> list() {
        return suppliers.findAllByOrderByNameAsc().stream().map(mapper::toResponse).toList();
    }

    @Transactional
    public SupplierResponse create(CreateSupplierRequest req) {
        Supplier s = new Supplier(req.name().trim());
        s.setGstin(req.gstin());
        s.setPhone(req.phone());
        s.setEmail(req.email() == null ? null : AuthService.normalizeEmail(req.email()));
        s.setAddress(req.address());
        if (req.leadTimeDays() != null) s.setLeadTimeDays(req.leadTimeDays());
        return mapper.toResponse(suppliers.save(s));
    }

    @Transactional
    public SupplierResponse update(long id, UpdateSupplierRequest req) {
        Supplier s = require(id);
        if (req.name() != null) s.setName(req.name().trim());
        if (req.gstin() != null) s.setGstin(req.gstin());
        if (req.phone() != null) s.setPhone(req.phone());
        if (req.email() != null) s.setEmail(AuthService.normalizeEmail(req.email()));
        if (req.address() != null) s.setAddress(req.address());
        if (req.leadTimeDays() != null) s.setLeadTimeDays(req.leadTimeDays());
        if (req.active() != null) s.setActive(req.active());
        return mapper.toResponse(s);
    }

    Supplier require(long id) {
        return suppliers.findById(id).orElseThrow(() -> ApiException.badRequest("SUPPLIER_NOT_FOUND", "Unknown supplier"));
    }
}
