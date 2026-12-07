package com.system.reportjob.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class CurrentActorTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nullArgumentWithoutContextHasNothingAndIsSystem() {
        assertFalse(CurrentActor.has(null, JobPermissions.DEFINITION_MANAGE));
        assertEquals(CurrentActor.SYSTEM, CurrentActor.id(null));
    }

    @Test
    void nullArgumentFallsBackToContextAnonymousAuthorities() {
        SecurityContextHolder.getContext()
                .setAuthentication(new AnonymousAuthenticationToken(
                        "k", "local-dev", List.of(new SimpleGrantedAuthority(JobPermissions.DEFINITION_MANAGE))));
        assertTrue(CurrentActor.has(null, JobPermissions.DEFINITION_MANAGE));
        assertFalse(CurrentActor.has(null, JobPermissions.TASK_MANAGE));
        assertEquals(CurrentActor.SYSTEM, CurrentActor.id(null));
    }

    @Test
    void anonymousWithoutJobAuthoritiesGetsNothing() {
        SecurityContextHolder.getContext()
                .setAuthentication(new AnonymousAuthenticationToken(
                        "k", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
        assertFalse(CurrentActor.has(null, JobPermissions.DEFINITION_MANAGE));
    }
}
