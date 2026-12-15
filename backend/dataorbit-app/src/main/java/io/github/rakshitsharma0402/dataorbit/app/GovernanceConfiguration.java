package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.governance.application.AuditRecorder;
import io.github.rakshitsharma0402.dataorbit.governance.application.AuditService;
import io.github.rakshitsharma0402.dataorbit.governance.infrastructure.JdbcAuditRepository;
import io.github.rakshitsharma0402.dataorbit.identity.api.AccountQueries;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires governance (specification 02, section 2.11): the audit log, the recorder that the outbox
 * relay delivers audited events to, and the audit queries. Governance asks identity whether a reader
 * is a platform administrator through its {@code PlatformAdministrators} port.
 */
@Configuration(proxyBeanMethods = false)
class GovernanceConfiguration {

    @Bean
    JdbcAuditRepository auditRepository(JdbcClient jdbc) {
        return new JdbcAuditRepository(jdbc, JsonMapper.builder().build());
    }

    @Bean
    AuditRecorder auditRecorder(JdbcAuditRepository repository, Clock clock) {
        return new AuditRecorder(repository, clock);
    }

    @Bean
    AuditService auditService(JdbcAuditRepository repository, AccessControl access, AccountQueries accounts) {
        return new AuditService(repository, access, accounts::isActivePlatformAdministrator);
    }
}
