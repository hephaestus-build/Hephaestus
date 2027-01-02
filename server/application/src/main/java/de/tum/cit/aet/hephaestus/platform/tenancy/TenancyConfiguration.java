package de.tum.cit.aet.hephaestus.platform.tenancy;

import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the workspace inspector on the application pool and counts each refusal. */
@Configuration
public class TenancyConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TenancyConfiguration.class);

    @Bean
    Counter tenancyParseFailureCounter(MeterRegistry registry) {
        return Counter.builder(CoreMetrics.TENANCY_PARSE_FAILURE_TOTAL)
                .description("SQL statements the workspace tenancy inspector could not analyze.")
                .tag("module", "tenancy")
                .register(registry);
    }

    @Bean
    TenancyViolationReporter tenancyViolationReporter(MeterRegistry registry) {
        return (sql, unguardedTables) -> {
            Set<String> labels = unguardedTables.isEmpty() ? Set.of("unknown") : unguardedTables;
            for (String table : labels) {
                registry.counter(
                                CoreMetrics.TENANCY_VIOLATION_TOTAL,
                                "module",
                                "tenancy",
                                "table",
                                table,
                                "mode",
                                "throw")
                        .increment();
            }
            log.warn("Tenancy violation (throw): {}", TenancyViolationException.reason(unguardedTables));
            throw new TenancyViolationException(unguardedTables);
        };
    }

    @Bean
    WorkspaceStatementInspector workspaceStatementInspector(
            WorkspaceScopedTables scopedTables, TenancyViolationReporter reporter, Counter tenancyParseFailureCounter) {
        return new WorkspaceStatementInspector(scopedTables, reporter, tenancyParseFailureCounter);
    }

    @Bean
    static WorkspaceConnections workspaceConnections() {
        return new WorkspaceConnections();
    }
}
