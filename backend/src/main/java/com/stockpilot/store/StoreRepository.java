package com.stockpilot.store;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StoreRepository extends JpaRepository<Store, Long> {

    boolean existsByCode(String code);

    List<Store> findAllByOrderByNameAsc();

    /** Explicit org filter: safe in root transactions too. */
    List<Store> findAllByOrgIdOrderByNameAsc(Long orgId);

    @Query("select s from AppUser u join u.stores s where u.id = :userId order by s.name")
    List<Store> findAssignedTo(long userId);
}
