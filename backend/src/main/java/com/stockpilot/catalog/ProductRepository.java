package com.stockpilot.catalog;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    /** List page: category fetched in the same query; variants are loaded separately for the page. */
    @Override
    @EntityGraph(attributePaths = "category")
    Page<Product> findAll(Specification<Product> spec, Pageable pageable);

    @Query("select distinct p from Product p left join fetch p.category left join fetch p.supplier "
            + "left join fetch p.variants where p.id = :id")
    Optional<Product> findDetail(long id);

    long countByActiveTrue();

    /** CSV import: a row joins an existing product with the same name and brand. */
    List<Product> findByNameIgnoreCaseAndBrandIgnoreCase(String name, String brand);

    List<Product> findByNameIgnoreCaseAndBrandIsNull(String name);
}
