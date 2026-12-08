package com.system.reportjob.infrastructure.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.system.reportjob.infrastructure.common.ApiResponse;

/**
 * Một filter chain cho mọi request: stateless OAuth2 resource server cho JWT do vsp-identity-service cấp (ES256,
 * JWKS). Authorities = từng phần tử claim {@code perms} (xem {@link JobPermissions}); phân quyền theo path + method,
 * path không khai báo = từ chối.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties({SecurityProperties.class, OAuth2ResourceServerProperties.class})
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    static final Set<String> LOCAL_PROFILES = Set.of("local", "dev");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityProperties props, Environment env)
            throws Exception {
        boolean localProfile = Arrays.stream(env.getActiveProfiles()).anyMatch(LOCAL_PROFILES::contains);

        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint(
                                (req, res, ex) -> writeError(res, 401, "Thiếu hoặc sai access token"))
                        .accessDeniedHandler((req, res, ex) -> writeError(res, 403, "Không có quyền truy cập")));

        if (!props.enabled()) {
            // Allow-list (không phải deny "prod"): profile khác tên hoặc không có profile vẫn fail.
            if (!localProfile) {
                throw new IllegalStateException("app.security.enabled=false is only allowed with profile local or dev");
            }
            log.warn("SECURITY DISABLED (app.security.enabled=false): every caller has every job.* permission."
                    + " Local use only.");
            List<GrantedAuthority> everything = JobPermissions.ALL.stream()
                    .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                    .toList();
            http.anonymous(a -> a.principal("local-dev").authorities(everything))
                    .authorizeHttpRequests(a -> a.anyRequest().permitAll());
            return http.build();
        }

        http.authorizeHttpRequests(a -> {
                    a.requestMatchers(
                                    "/actuator/health/**", "/actuator/health", "/actuator/info", "/actuator/prometheus")
                            .permitAll();
                    if (localProfile) {
                        a.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                                .permitAll();
                    }
                    a.requestMatchers(HttpMethod.GET, "/api/tasks/**", "/api/task-history/**")
                            .hasAuthority(JobPermissions.TASK_VIEW)
                            .requestMatchers(HttpMethod.POST, "/api/tasks/start/*", "/api/tasks/trigger-now/*")
                            .hasAuthority(JobPermissions.TASK_OPERATE)
                            .requestMatchers(HttpMethod.PUT, "/api/tasks/pause/*", "/api/tasks/resume/*")
                            .hasAuthority(JobPermissions.TASK_OPERATE)
                            // Sửa task (manage); giữ sau pause/resume (operate) như thứ tự trong spec 4.5
                            .requestMatchers(HttpMethod.PUT, "/api/tasks/*")
                            .hasAuthority(JobPermissions.TASK_MANAGE)
                            .requestMatchers(HttpMethod.POST, "/api/tasks", "/api/tasks/schedule-preview")
                            .hasAuthority(JobPermissions.TASK_MANAGE)
                            .requestMatchers(HttpMethod.DELETE, "/api/tasks/*")
                            .hasAuthority(JobPermissions.TASK_MANAGE)
                            .requestMatchers(HttpMethod.GET, "/api/job-definitions", "/api/job-definitions/**")
                            .hasAnyAuthority(JobPermissions.TASK_MANAGE, JobPermissions.DEFINITION_MANAGE)
                            .requestMatchers(HttpMethod.POST, "/api/job-definitions", "/api/job-definitions/**")
                            .hasAuthority(JobPermissions.DEFINITION_MANAGE)
                            .requestMatchers(HttpMethod.PUT, "/api/job-definitions/**")
                            .hasAuthority(JobPermissions.DEFINITION_MANAGE)
                            .requestMatchers(HttpMethod.DELETE, "/api/job-definitions/**")
                            .hasAuthority(JobPermissions.DEFINITION_MANAGE)
                            .requestMatchers(
                                    HttpMethod.GET, "/api/company-pgp-key-configs", "/api/company-pgp-key-configs/**")
                            .hasAuthority(JobPermissions.PGP_KEY_VIEW)
                            .requestMatchers(
                                    HttpMethod.POST, "/api/company-pgp-key-configs", "/api/company-pgp-key-configs/**")
                            .hasAuthority(JobPermissions.PGP_KEY_MANAGE)
                            .requestMatchers(HttpMethod.PUT, "/api/company-pgp-key-configs/**")
                            .hasAuthority(JobPermissions.PGP_KEY_MANAGE)
                            .requestMatchers(HttpMethod.DELETE, "/api/company-pgp-key-configs/**")
                            .hasAuthority(JobPermissions.PGP_KEY_MANAGE)
                            .anyRequest()
                            .denyAll();
                })
                .oauth2ResourceServer(o -> o.authenticationEntryPoint(
                                (req, res, ex) -> writeError(res, 401, "Thiếu hoặc sai access token"))
                        .accessDeniedHandler((req, res, ex) -> writeError(res, 403, "Không có quyền truy cập"))
                        .jwt(j -> j.jwtAuthenticationConverter(jwtAuthenticationConverter())));
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(OAuth2ResourceServerProperties resourceServer, SecurityProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(
                        resourceServer.getJwt().getJwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.ES256)
                .build();
        decoder.setJwtValidator(
                props.issuer().isBlank()
                        ? JwtValidators.createDefault()
                        : JwtValidators.createDefaultWithIssuer(props.issuer()));
        return decoder;
    }

    /** Chặn Spring Boot tự sinh user + password mặc định (app không dùng form/basic login). */
    @Bean
    InMemoryUserDetailsManager noLocalUsers() {
        return new InMemoryUserDetailsManager();
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new PermsAuthoritiesConverter());
        return converter;
    }

    /** Authorities = claim {@code perms} as-is; {@code sub} bắt buộc là UUID (actor của audit). */
    static final class PermsAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {
        @Override
        public Collection<GrantedAuthority> convert(Jwt jwt) {
            requireUuidSubject(jwt);
            List<GrantedAuthority> out = new ArrayList<>();
            List<String> perms = jwt.getClaimAsStringList("perms");
            if (perms != null) {
                perms.forEach(p -> out.add(new SimpleGrantedAuthority(p)));
            }
            return out;
        }

        private static void requireUuidSubject(Jwt jwt) {
            String subject = jwt.getSubject();
            try {
                UUID.fromString(subject == null ? "" : subject);
            } catch (IllegalArgumentException e) {
                // AuthenticationException -> entry point 401 (lỗi khác từ converter sẽ thành 500)
                throw new InvalidBearerTokenException("JWT sub phải là UUID");
            }
        }
    }

    private static void writeError(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write(JSON.writeValueAsString(ApiResponse.error(status, message)));
    }
}
