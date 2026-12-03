package com.system.reportjob.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param enabled false = mọi request có actor UUID 0 và đủ quyền {@code job.*} (chỉ được khi profile {@code
 *     local}/{@code dev} đang bật, ngược lại fail lúc khởi động)
 * @param issuer {@code iss} kỳ vọng (tuỳ chọn); rỗng = chỉ verify chữ ký + hạn
 */
@ConfigurationProperties("app.security")
public record SecurityProperties(boolean enabled, String issuer) {

    public SecurityProperties {
        issuer = issuer == null ? "" : issuer;
    }
}
