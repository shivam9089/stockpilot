package com.stockpilot.catalog;

import com.stockpilot.catalog.CatalogDtos.CategoryRequest;
import com.stockpilot.catalog.CatalogDtos.CategoryResponse;
import com.stockpilot.common.error.ApiException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    private final CategoryRepository categories;

    public CategoryService(CategoryRepository categories) {
        this.categories = categories;
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> list() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : categories.countActiveProducts()) counts.put((Long) row[0], (Long) row[1]);
        return categories.findAllByOrderByNameAsc().stream()
                .map(c -> new CategoryResponse(c.getId(), c.getName(),
                        c.getParent() == null ? null : c.getParent().getId(), counts.getOrDefault(c.getId(), 0L)))
                .toList();
    }

    @Transactional
    public CategoryResponse create(CategoryRequest req) {
        String name = req.name().trim();
        if (categories.existsByNameIgnoreCase(name)) {
            throw ApiException.conflict("DUPLICATE_CATEGORY", "A category with this name already exists");
        }
        Category saved = categories.save(new Category(name, parent(req.parentId(), null)));
        return new CategoryResponse(saved.getId(), saved.getName(), req.parentId(), 0);
    }

    @Transactional
    public CategoryResponse update(long id, CategoryRequest req) {
        Category c = require(id);
        String name = req.name().trim();
        if (!c.getName().equalsIgnoreCase(name) && categories.existsByNameIgnoreCase(name)) {
            throw ApiException.conflict("DUPLICATE_CATEGORY", "A category with this name already exists");
        }
        c.setName(name);
        c.setParent(parent(req.parentId(), c));
        return new CategoryResponse(c.getId(), c.getName(), req.parentId(), 0);
    }

    Category require(long id) {
        return categories.findById(id).orElseThrow(() -> ApiException.badRequest("CATEGORY_NOT_FOUND", "Unknown category"));
    }

    /** One level of nesting is enough for a shop catalog ("Medicines › Pain relief"). */
    private Category parent(Long parentId, Category self) {
        if (parentId == null) return null;
        Category parent = require(parentId);
        if (self != null && parent.getId().equals(self.getId())) {
            throw ApiException.badRequest("VALIDATION_FAILED", "A category can't be its own parent");
        }
        if (parent.getParent() != null) {
            throw ApiException.badRequest("VALIDATION_FAILED", "Categories can only be nested one level deep");
        }
        return parent;
    }
}
