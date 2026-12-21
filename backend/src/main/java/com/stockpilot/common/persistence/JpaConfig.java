package com.stockpilot.common.persistence;

import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.tenancy.TenantIdentifierResolver;
import java.util.Optional;
import org.hibernate.cfg.MultiTenancySettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@Configuration
@EnableJpaAuditing
public class JpaConfig {

    @Bean
    HibernatePropertiesCustomizer tenancy(TenantIdentifierResolver resolver) {
        return props -> props.put(MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
    }

    /** Fills created_by / updated_by with the signed-in user's id. */
    @Bean
    AuditorAware<Long> auditorAware() {
        return () -> Optional.ofNullable(CurrentUser.orNull()).map(u -> u.userId());
    }
}
