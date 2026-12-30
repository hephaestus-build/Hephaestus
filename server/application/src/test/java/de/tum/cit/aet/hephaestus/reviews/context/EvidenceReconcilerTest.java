package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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

/** One reconcile pass: the copies without an owner, then the recorded inputs of ended attempts. */
class EvidenceReconcilerTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");

    private final EvidenceSpool spool = mock(EvidenceSpool.class);
    private final FabricLayout layout = mock(FabricLayout.class);
    private final AttemptInputs inputs = mock(AttemptInputs.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private EvidenceReconciler reconciler;

    @BeforeEach
    void setUp() {
        when(layout.spool()).thenReturn(spool);
        reconciler = new EvidenceReconciler(layout, inputs, Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    @Test
    void shouldNotCallAPassThatLeftACopyASuccess() {
        when(spool.reconcile()).thenReturn(2);

        reconciler.reconcile();

        assertThat(failures()).as("each copy that remains").isEqualTo(2);
        assertThat(lastSuccess())
                .as("the stalled-reconcile alert sees a copy that cleanup cannot remove")
                .isZero();
        verify(inputs).removeEnded();
    }

    @Test
    void shouldCountIndependentFailuresAndRunEveryCleanup() {
        when(spool.reconcile()).thenThrow(new IllegalStateException("disk unavailable"));
        when(inputs.removeEnded()).thenThrow(new IllegalStateException("inputs unavailable"));
        reconciler.reconcile();
        assertThat(failures()).isEqualTo(2);
        assertThat(lastSuccess()).isZero();

        doReturn(0).when(spool).reconcile();
        doReturn(100).when(inputs).removeEnded();
        reconciler.reconcile();
        assertThat(lastSuccess()).isEqualTo((double) NOW.getEpochSecond());
        assertThat(failures()).isEqualTo(2);
    }

    private double lastSuccess() {
        return meters.get(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS).gauge().value();
    }

    private double failures() {
        return meters.get(AgentMetrics.EVIDENCE_RECONCILE_FAILURES).counter().count();
    }
}
