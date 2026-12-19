package de.tum.cit.aet.hephaestus.accounts.core.auth.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class AuthMetricsTest extends BaseUnitTest {

    @ParameterizedTest
    @EnumSource(InstalledClientKind.class)
    void rotationGraceOfEachClientKindStartsAtZeroAndCountsItsFirstAnswer(InstalledClientKind kind) {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AuthMetrics metrics = new AuthMetrics(registry);
        var counter = registry.get("auth.client_session.rotation_grace")
                .tag("client_kind", kind.name())
                .counter();

        assertThat(counter.count()).isZero();

        metrics.recordClientRotationGrace(kind);

        assertThat(counter.count()).isEqualTo(1);
    }
}
