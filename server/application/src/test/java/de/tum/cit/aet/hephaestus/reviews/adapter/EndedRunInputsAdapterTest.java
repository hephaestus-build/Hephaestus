package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class EndedRunInputsAdapterTest extends BaseUnitTest {
    @Test
    void shouldCloseTheInputsThatThisServerHoldsForAnEndedRun() {
        var runs = mock(AgentRuns.class);
        var custody = new ReviewAttemptCustody(runs);
        var attempt = new AdmissionIdentity(UUID.randomUUID(), 7, 0, UUID.randomUUID());
        var closed = new AtomicInteger();
        custody.hold(
                attempt,
                () -> new PreparedJobInputs(Map.of(), List.of(), List.of(closed::incrementAndGet), null, null));
        when(runs.facts(new AgentRunRef(attempt.runId(), 7)))
                .thenReturn(Optional.of(new AgentRunFacts(
                        attempt.runId(),
                        AgentRunKind.REVIEW,
                        AgentRunBand.BATCH,
                        "review:1",
                        AgentRunState.ENDED,
                        1,
                        0,
                        Instant.EPOCH,
                        null,
                        null,
                        Instant.EPOCH,
                        Instant.EPOCH)));

        new EndedRunInputsAdapter(custody).releaseEnded();

        assertThat(closed).hasValue(1);
    }
}
