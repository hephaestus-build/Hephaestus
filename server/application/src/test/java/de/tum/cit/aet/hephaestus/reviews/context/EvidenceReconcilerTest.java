package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.fabric.EvidenceSpool;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EvidenceReconcilerTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");

    private final EvidenceSpool spool = mock(EvidenceSpool.class);
    private final FabricLayout layout = mock(FabricLayout.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private EvidenceReconciler reconciler;

    @BeforeEach
    void setUp() {
        when(layout.spool()).thenReturn(spool);
        reconciler = new EvidenceReconciler(layout, Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    @Test
    void shouldNotCallAPassThatLeftACopyASuccess() {
        when(spool.reconcile()).thenReturn(2);

        reconciler.reconcile();

        assertThat(failures()).as("each copy that remains").isEqualTo(2);
        assertThat(lastSuccess())
                .as("the stalled-reconcile alert sees a copy that cleanup cannot remove")
                .isZero();
    }

    @Test
    void shouldCountAFailedPassAndRecoverWithTheNextOne() {
        when(spool.reconcile()).thenThrow(new IllegalStateException("disk unavailable"));
        reconciler.reconcile();
        assertThat(failures()).isOne();
        assertThat(lastSuccess()).isZero();

        doReturn(0).when(spool).reconcile();
        reconciler.reconcile();
        assertThat(lastSuccess()).isEqualTo((double) NOW.getEpochSecond());
        assertThat(failures()).isOne();
    }

    private double lastSuccess() {
        return meters.get(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS).gauge().value();
    }

    private double failures() {
        return meters.get(AgentMetrics.EVIDENCE_RECONCILE_FAILURES).counter().count();
    }
}
