package com.masrufi.framework.infrastructure.persistence.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.masrufi.framework.infrastructure.persistence.murabaha.AgentKillSwitchJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.AgentMandateJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.CharityDonationJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.IdempotencyRecordJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaFinancingCaseJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.MurabahaPaymentJpaEntity;
import com.masrufi.framework.infrastructure.persistence.murabaha.OutboxEventJpaEntity;
import com.masrufi.framework.infrastructure.persistence.waterfall.PaymentWaterfallLedgerJpaEntity;
import jakarta.persistence.EntityListeners;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Persistable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ComplianceAuditEntityListenerTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsPersistUpdateAndRemoveWithAndWithoutPrincipal() {
        Logger auditLogger = (Logger) LoggerFactory.getLogger("COMPLIANCE_AUDIT");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        auditLogger.addAppender(appender);
        try {
            ComplianceAuditEntityListener listener = new ComplianceAuditEntityListener();

            Persistable<String> entity = new Persistable<>() {
                @Override
                public String getId() {
                    return "case-audit-001";
                }

                @Override
                public boolean isNew() {
                    return true;
                }
            };

            assertThatCode(() -> listener.onPrePersist(entity)).doesNotThrowAnyException();
            assertThatCode(() -> listener.onPreUpdate(null)).doesNotThrowAnyException();

            SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("agent-1", null));
            assertThatCode(() -> listener.onPreRemove(entity)).doesNotThrowAnyException();

            assertThat(appender.list).hasSize(3);
            assertThat(appender.list.get(0).getFormattedMessage())
                .contains("operation=PERSIST")
                .contains("entityId=case-audit-001")
                .contains("actor=system");
            assertThat(appender.list.get(1).getFormattedMessage())
                .contains("operation=UPDATE")
                .contains("entity=UNKNOWN")
                .contains("entityId=none")
                .contains("actor=system");
            assertThat(appender.list.get(2).getFormattedMessage())
                .contains("operation=REMOVE")
                .contains("entityId=case-audit-001")
                .contains("actor=agent-1");
        } finally {
            auditLogger.detachAppender(appender);
        }
    }

    @Test
    void sanitizesLogInjectionAndRedactsSecretsInActorAndEntityId() {
        Logger auditLogger = (Logger) LoggerFactory.getLogger("COMPLIANCE_AUDIT");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        auditLogger.addAppender(appender);
        try {
            ComplianceAuditEntityListener listener = new ComplianceAuditEntityListener();
            String maliciousPrincipal =
                "agent-1\r\nFORGED_LOG=1 Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJsZWFrIn0.sig12345";
            SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(maliciousPrincipal, null));

            Persistable<String> entity = new Persistable<>() {
                @Override
                public String getId() {
                    return "case-1\nINJECTED";
                }

                @Override
                public boolean isNew() {
                    return false;
                }
            };

            listener.onPreUpdate(entity);

            assertThat(appender.list).hasSize(1);
            String msg = appender.list.get(0).getFormattedMessage();
            assertThat(msg).doesNotContain("\r").doesNotContain("\n");
            assertThat(msg).doesNotContain("eyJhbGciOiJSUzI1NiJ9");
            assertThat(msg).contains("[REDACTED]");
        } finally {
            auditLogger.detachAppender(appender);
        }
    }

    @Test
    void allOperationalPersistenceEntitiesRegisterComplianceAuditListener() {
        List<Class<?>> operationalEntities = List.of(
            MurabahaFinancingCaseJpaEntity.class,
            AgentMandateJpaEntity.class,
            AgentKillSwitchJpaEntity.class,
            MurabahaPaymentJpaEntity.class,
            CharityDonationJpaEntity.class,
            IdempotencyRecordJpaEntity.class,
            OutboxEventJpaEntity.class,
            PaymentWaterfallLedgerJpaEntity.class
        );

        for (Class<?> entityClass : operationalEntities) {
            EntityListeners listeners = entityClass.getAnnotation(EntityListeners.class);
            assertThat(listeners)
                .as("%s must register @EntityListeners(ComplianceAuditEntityListener.class)", entityClass.getSimpleName())
                .isNotNull();
            assertThat(Arrays.asList(listeners.value()))
                .as("%s must include ComplianceAuditEntityListener", entityClass.getSimpleName())
                .contains(ComplianceAuditEntityListener.class);
        }
    }
}
