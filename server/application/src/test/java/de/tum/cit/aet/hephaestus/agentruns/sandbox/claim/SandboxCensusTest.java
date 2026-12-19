package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxCensus.ClaimPhase;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SandboxCensusTest {

    private record Row(String getKind, String getState, String getClaimName)
            implements AgentSandboxRepository.SandboxRow {
        @Override
        public UUID getId() {
            return UUID.nameUUIDFromBytes(getClaimName.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public long getWorkspaceId() {
            return 1;
        }

        @Override
        public String getSubjectKey() {
            return "review:" + getClaimName;
        }

        @Override
        public Instant getShutdownAt() {
            return Instant.EPOCH;
        }
    }

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private double gauge(String kind, String state, String claim) {
        return meters.get(AgentMetrics.AGENT_SANDBOX_SANDBOXES)
                .tag("kind", kind)
                .tag("state", state)
                .tag("claim", claim)
                .gauge()
                .value();
    }

    @Test
    void shouldCountEachRowByItsKindStateAndTheClaimPhaseThatTheListShows() {
        var census = new SandboxCensus(meters);
        var rows = List.<AgentSandboxRepository.SandboxRow>of(
                // As after the November 30 rollout: ready rows whose Pods exited.
                new Row("REVIEW", "READY", "agent-exited-1"),
                new Row("REVIEW", "READY", "agent-exited-2"),
                new Row("REVIEW", "READY", "agent-running"),
                new Row("REVIEW", "REQUESTED", "agent-creating"),
                new Row("CONVERSATION", "DELETING", "agent-going"));
        var listed = List.of(
                new SandboxClaims.ListedClaim("agent-exited-1", true),
                new SandboxClaims.ListedClaim("agent-exited-2", true),
                new SandboxClaims.ListedClaim("agent-running", false),
                new SandboxClaims.ListedClaim("agent-orphan", false));

        census.record(rows, listed);

        assertThat(gauge("review", "ready", "finished")).isEqualTo(2);
        assertThat(gauge("review", "ready", "running")).isEqualTo(1);
        assertThat(gauge("review", "requested", "missing"))
                .as("a claim that is not created yet is missing from the list")
                .isEqualTo(1);
        assertThat(gauge("conversation", "deleting", "missing")).isEqualTo(1);
        assertThat(gauge("review", "requested", "running")).isZero();
    }

    @Test
    void shouldExportEverySeriesFromTheStartAndResetASlotThatTheNextPassDoesNotSee() {
        var census = new SandboxCensus(meters);
        int series = AgentSandboxKind.values().length * AgentSandboxState.values().length * ClaimPhase.values().length;

        assertThat(meters.find(AgentMetrics.AGENT_SANDBOX_SANDBOXES).gauges()).hasSize(series);
        assertThat(gauge("review", "ready", "finished")).isZero();

        census.record(
                List.of(new Row("REVIEW", "READY", "agent-exited")),
                List.of(new SandboxClaims.ListedClaim("agent-exited", true)));
        assertThat(gauge("review", "ready", "finished")).isEqualTo(1);

        census.record(List.of(), List.of());
        assertThat(gauge("review", "ready", "finished")).isZero();
    }
}
