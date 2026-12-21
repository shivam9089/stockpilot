package com.stockpilot.catalog;

import com.stockpilot.catalog.CatalogDtos.CategoryRef;
import com.stockpilot.catalog.CatalogDtos.ProductDetail;
import com.stockpilot.catalog.CatalogDtos.SupplierRef;
import com.stockpilot.catalog.CatalogDtos.SupplierResponse;
import com.stockpilot.catalog.CatalogDtos.VariantResponse;
import java.util.List;
import org.mapstruct.Mapper;

/**
 * Entity → DTO mapping, generated at compile time (no reflection). The build fails if a DTO
 * field has no source (unmappedTargetPolicy=ERROR), so new fields can't be forgotten.
 */
@Mapper
public interface CatalogMapper {

    VariantResponse toResponse(ProductVariant variant);

    List<VariantResponse> toVariantResponses(List<ProductVariant> variants);

    SupplierResponse toResponse(Supplier supplier);

    CategoryRef toRef(Category category);

    SupplierRef toRef(Supplier supplier);

    ProductDetail toDetail(Product product);
}
