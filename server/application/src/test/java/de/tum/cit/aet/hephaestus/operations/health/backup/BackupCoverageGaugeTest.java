package de.tum.cit.aet.hephaestus.operations.health.backup;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class BackupCoverageGaugeTest extends BaseUnitTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BackupScheduleProperties.class)
    static class Scanned {}

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(Scanned.class, BackupCoverageGauge.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

    @ParameterizedTest
    @CsvSource({"SCHEDULED, 1", "EXTERNAL, 1", "NONE, 0"})
    void shouldReportWhetherTheDatabaseHasABackup(BackupScheduleProperties.Coverage coverage, double expected) {
        MeterRegistry registry = new SimpleMeterRegistry();

        new BackupCoverageGauge(new BackupScheduleProperties("", List.of(), coverage), registry);

        assertThat(configured(registry)).isEqualTo(expected);
    }

    @Test
    void shouldReportABackupWhenNoChartSetsTheCoverage() {
        // Local development and tests run without the chart, which alone knows that the bundled database has none.
        contextRunner.run(context ->
                assertThat(configured(context.getBean(MeterRegistry.class))).isEqualTo(1));
    }

    @Test
    void shouldReportNoBackupWhenTheChartSaysSo() {
        contextRunner
                .withPropertyValues("hephaestus.database.backup.coverage=NONE")
                .run(context -> assertThat(configured(context.getBean(MeterRegistry.class)))
                        .isEqualTo(0));
    }

    private static double configured(MeterRegistry registry) {
        return registry.get(CoreMetrics.DATABASE_BACKUP_CONFIGURED).gauge().value();
    }
}
