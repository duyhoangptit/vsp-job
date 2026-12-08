package com.system.reportjob.infrastructure.security;

import java.util.UUID;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** Danh tính người thao tác lấy từ JWT {@code sub}; vắng danh tính (hoặc tắt bảo mật) = UUID toàn số 0. */
public final class CurrentActor {

    public static final UUID SYSTEM = new UUID(0L, 0L);

    private CurrentActor() {}

    /**
     * Spring MVC giải {@code Authentication} qua {@code request.getUserPrincipal()}, vốn trả null cho token anonymous
     * (chế độ tắt bảo mật dùng anonymous mang đủ quyền); khi đó đọc SecurityContext. Bảo mật BẬT: anonymous không có
     * quyền {@code job.*} nên fallback không cấp thêm gì.
     */
    private static Authentication resolve(Authentication authentication) {
        return authentication != null
                ? authentication
                : SecurityContextHolder.getContext().getAuthentication();
    }

    public static UUID id(Authentication argument) {
        Authentication authentication = resolve(argument);
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return SYSTEM;
        }
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            return UUID.fromString(jwt.getSubject());
        }
        return SYSTEM;
    }

    public static boolean has(Authentication argument, String perm) {
        Authentication authentication = resolve(argument);
        return authentication != null
                && authentication.getAuthorities().stream().anyMatch(a -> perm.equals(a.getAuthority()));
    }
}
