package com.system.reportjob.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

/** Công tắc {@code app.security.enabled=false} chỉ chạy được với profile local/dev. */
class SecurityDisabledGuardTest {

    private WebApplicationContextRunner runner(String... profiles) {
        return new WebApplicationContextRunner()
                .withUserConfiguration(SecurityConfig.class)
                .withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles(profiles))
                .withPropertyValues(
                        "app.security.enabled=false",
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:1/jwks.json");
    }

    @Test
    void contextFailsWhenDisabledOutsideLocalOrDev() {
        runner("test").run(ctx -> assertThat(ctx)
                .hasFailed()
                .getFailure()
                .rootCause()
                .hasMessageContaining("only allowed with profile local or dev"));
    }

    @Test
    void contextFailsWhenDisabledWithoutAnyProfile() {
        runner().run(ctx -> assertThat(ctx)
                .hasFailed()
                .getFailure()
                .rootCause()
                .hasMessageContaining("only allowed with profile local or dev"));
    }

    @Test
    void contextStartsWhenDisabledWithLocalProfile() {
        runner("local").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void anonymousActorIsZeroUuid() {
        var anonymous = new AnonymousAuthenticationToken(
                "k", "local-dev", AuthorityUtils.createAuthorityList(JobPermissions.TASK_VIEW));
        assertThat(CurrentActor.id(anonymous)).hasToString("00000000-0000-0000-0000-000000000000");
        assertThat(CurrentActor.id(null)).isEqualTo(CurrentActor.SYSTEM);
        assertThat(CurrentActor.has(anonymous, JobPermissions.TASK_VIEW)).isTrue();
        assertThat(CurrentActor.has(anonymous, JobPermissions.TASK_MANAGE)).isFalse();
        assertThat(CurrentActor.has(null, JobPermissions.TASK_VIEW)).isFalse();
    }
}
