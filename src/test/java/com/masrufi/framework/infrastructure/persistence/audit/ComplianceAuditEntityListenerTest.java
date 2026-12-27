package com.masrufi.framework.infrastructure.persistence.audit;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ComplianceAuditEntityListenerTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsPersistUpdateAndRemoveWithAndWithoutPrincipal() {
        ComplianceAuditEntityListener listener = new ComplianceAuditEntityListener();

        assertThatCode(() -> listener.onPrePersist(new Object())).doesNotThrowAnyException();
        assertThatCode(() -> listener.onPreUpdate(null)).doesNotThrowAnyException();

        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("agent-1", null));
        assertThatCode(() -> listener.onPreRemove(new Object())).doesNotThrowAnyException();
    }
}
