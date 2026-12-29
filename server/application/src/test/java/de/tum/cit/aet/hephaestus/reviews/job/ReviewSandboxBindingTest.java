package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReviewSandboxBindingTest extends BaseUnitTest {
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final AgentSandboxes owner = mock(AgentSandboxes.class);
    private final ReviewSandboxBinding binding =
            new ReviewSandboxBinding(jobs, assignments, owner, mock(AfterReview.class));
    private final UUID run = UUID.randomUUID();
    private final UUID review = UUID.randomUUID();
    private final ReviewJob job = new ReviewJob();

    @Test
    void shouldBindEachClaimToItsSandboxAndPhase() {
        job.setConfigSnapshot(new JsonMapper().createObjectNode());
        var measuring = sandbox();
        when(owner.hold(measuring, true)).thenReturn(true);
        binding.bind(measuring, job);
        verify(owner).hold(measuring, true);
        claim(0);

        binding.require(request(measuring, 0), false);
        assertThatThrownBy(() -> binding.require(request(measuring, 0), true)).isInstanceOf(StaleRunException.class);

        var writing = sandbox();
        when(owner.hold(writing, true)).thenReturn(true);
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        binding.bind(writing, job);
        verify(owner).hold(writing, true);
        claim(1);

        binding.require(request(writing, 1), true);
        assertThatThrownBy(() -> binding.require(request(writing, 1), false)).isInstanceOf(StaleRunException.class);
        assertThatThrownBy(() -> binding.require(request(measuring, 1))).isInstanceOf(StaleRunException.class);
        assertThat(ReviewSandboxBinding.feedback(job.getConfigSnapshot())).isTrue();
    }

    private AgentSandboxes.LiveSandbox sandbox() {
        return new AgentSandboxes.LiveSandbox(UUID.randomUUID(), 1, "review:" + review, AgentSandboxKind.REVIEW);
    }

    private SandboxRun request(AgentSandboxes.LiveSandbox sandbox, int attempt) {
        return new SandboxRun(
                sandbox, new AgentRunFence(run, 1, ReviewRunKind.epoch(attempt)), AgentRunKind.REVIEW, attempt);
    }

    private void claim(int attempt) {
        when(jobs.findCallByRun(run, 1))
                .thenReturn(Optional.of(new ReviewJobRepository.ReviewJobCall(
                        UUID.randomUUID(),
                        1,
                        review,
                        run,
                        ReviewJobStatus.RUNNING,
                        attempt,
                        null,
                        job.getConfigSnapshot(),
                        new ReviewJobInput(1, List.of()),
                        null,
                        null)));
    }
}
