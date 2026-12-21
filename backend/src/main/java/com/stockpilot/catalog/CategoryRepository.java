package com.stockpilot.catalog;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    boolean existsByNameIgnoreCase(String name);

    java.util.Optional<Category> findByNameIgnoreCase(String name);

    List<Category> findAllByOrderByNameAsc();

    /** [categoryId, productCount] for active products. */
    @Query("select p.category.id, count(p) from Product p where p.active = true and p.category is not null group by p.category.id")
    List<Object[]> countActiveProducts();
}
