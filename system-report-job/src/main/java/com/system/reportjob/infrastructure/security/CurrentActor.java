package com.system.reportjob.infrastructure.security;

import java.util.UUID;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/** Danh tính người thao tác lấy từ JWT {@code sub}; vắng danh tính (hoặc tắt bảo mật) = UUID toàn số 0. */
public final class CurrentActor {

    public static final UUID SYSTEM = new UUID(0L, 0L);

    private CurrentActor() {}

    public static UUID id(Authentication authentication) {
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return SYSTEM;
        }
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            return UUID.fromString(jwt.getSubject());
        }
        return SYSTEM;
    }

    public static boolean has(Authentication authentication, String perm) {
        return authentication != null
                && authentication.getAuthorities().stream().anyMatch(a -> perm.equals(a.getAuthority()));
    }
}
