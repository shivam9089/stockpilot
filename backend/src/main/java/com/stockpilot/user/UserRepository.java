package com.stockpilot.user;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<AppUser, Long> {

    /** Only meaningful in a root transaction (login): in a tenant session it only searches that org. */
    Optional<AppUser> findByEmail(String email);

    /**
     * Emails are unique platform-wide, so this must look across tenants. Native SQL is not
     * tenant-filtered by Hibernate, which is exactly what we want here.
     */
    @Query(value = "select exists(select 1 from users where email = cast(:email as citext))", nativeQuery = true)
    boolean emailExistsAnywhere(String email);

    @EntityGraph(attributePaths = "stores")
    List<AppUser> findAllByOrderByNameAsc();

    @EntityGraph(attributePaths = "stores")
    Optional<AppUser> findWithStoresById(long id);

    @Query("select count(s) > 0 from AppUser u join u.stores s where u.id = :userId and s.id = :storeId")
    boolean isAssignedToStore(long userId, long storeId);
}
