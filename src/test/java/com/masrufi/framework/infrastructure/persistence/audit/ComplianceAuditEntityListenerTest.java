package com.masrufi.framework.infrastructure.persistence.audit;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ComplianceAuditEntityListenerTest {

    private Logger auditLogger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        auditLogger = (Logger) LoggerFactory.getLogger("COMPLIANCE_AUDIT");
        appender = new ListAppender<>();
        appender.start();
        auditLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        auditLogger.detachAppender(appender);
        appender.stop();
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsPersistUpdateAndRemoveWithActorAndRedaction() {
        ComplianceAuditEntityListener listener = new ComplianceAuditEntityListener();

        listener.onPrePersist("sample-entity");
        listener.onPreUpdate(null);

        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("agent-1", null));
        listener.onPreRemove("sample-entity");

        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("Bearer eyJhbGciOiJFUzI1NiJ9.payload.sig", null));
        listener.onPrePersist("secret-bearing-actor");

        assertThat(appender.list).hasSize(4);
        assertThat(appender.list.get(0).getFormattedMessage())
                .contains("compliance_audit")
                .contains("operation=PERSIST")
                .contains("entity=String")
                .contains("actor=system");
        assertThat(appender.list.get(1).getFormattedMessage())
                .contains("operation=UPDATE")
                .contains("entity=UNKNOWN")
                .contains("actor=system");
        assertThat(appender.list.get(2).getFormattedMessage())
                .contains("operation=REMOVE")
                .contains("entity=String")
                .contains("actor=agent-1");
        assertThat(appender.list.get(3).getFormattedMessage())
                .contains("operation=PERSIST")
                .doesNotContain("eyJhbGciOiJFUzI1NiJ9");
    }
}
