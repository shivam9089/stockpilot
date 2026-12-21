package com.stockpilot.common.security;

import com.stockpilot.user.Role;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(AppProperties.class)
public class SecurityConfig {

    private static final String AUTH = "/api/v1/auth/";

    @Bean
    SecurityFilterChain api(HttpSecurity http, JwtService jwt) throws Exception {
        http.csrf(c -> c.disable()) // no cookie auth except the refresh cookie, which is SameSite=Lax + path-scoped
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST, AUTH + "register", AUTH + "login", AUTH + "refresh",
                                AUTH + "logout", AUTH + "forgot-password", AUTH + "reset-password",
                                AUTH + "invites/preview", AUTH + "invites/accept").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/meta", "/actuator/health", "/actuator/health/**", "/actuator/prometheus",
                                "/api/docs", "/api/docs/**", "/api/openapi.json", "/api/openapi.json/**",
                                "/swagger-ui/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(j -> j.decoder(jwt.decoder()).jwtAuthenticationConverter(toAuthUser()))
                        .authenticationEntryPoint(SecurityProblemHandlers.entryPoint())
                        .accessDeniedHandler(SecurityProblemHandlers.accessDenied()))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(SecurityProblemHandlers.entryPoint())
                        .accessDeniedHandler(SecurityProblemHandlers.accessDenied()))
                .addFilterAfter(new TenantFilter(), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(JwtService jwt) {
        return jwt.decoder();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder(); // bcrypt, with {id} prefix for upgrades
    }

    /**
     * Auth endpoints other than /me ignore the Authorization header, so an expired access token
     * sent along with /auth/refresh can't turn the refresh into a 401.
     */
    private static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver fallback = new DefaultBearerTokenResolver();
        return request -> {
            String path = request.getRequestURI();
            if (path.startsWith(AUTH) && !path.equals(AUTH + "me")) return null;
            return fallback.resolve(request);
        };
    }

    private static Converter<Jwt, AbstractAuthenticationToken> toAuthUser() {
        return jwt -> {
            Role role = Role.valueOf(jwt.getClaimAsString("role"));
            AuthUser user = new AuthUser(Long.parseLong(jwt.getSubject()),
                    ((Number) jwt.getClaim("org")).longValue(), role);
            return UsernamePasswordAuthenticationToken.authenticated(user, jwt,
                    List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
        };
    }
}
