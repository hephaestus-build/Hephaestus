package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPools;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class ReviewPoolAdmissionTest {
    private static final long POOL_ID = 7;

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final LlmCallPools pools = mock(LlmCallPools.class);
    private final ReviewPoolAdmission admission = new ReviewPoolAdmission(
            jobs,
            pools,
            mock(RunModelAdmission.class),
            mock(ReviewAssignmentProgress.class),
            mock(ReviewJobAssignments.class),
            mock(AgentRuns.class),
            mock(ActiveWorkspaceIds.class),
            mock(ReviewSourceHold.class),
            new SimpleMeterRegistry());

    @Test
    void shouldAdmitAnotherWorkspaceWhileAReviewRunsWhenThePoolHasRoom() {
        var load = load(4, null);
        assertThat(claim(1)).isTrue();

        running(load);
        when(pools.admissionSpacing()).thenReturn(Duration.ofSeconds(30));
        assertThat(claim(2)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldAdmitBothWorkspacesInTurnWhenThePoolHasOnePlace(int learned) {
        var load = load(learned, null);
        assertThat(claim(1)).isTrue();

        running(load);
        assertThat(claim(2)).isFalse();

        when(load.getRunning()).thenReturn(0L);
        assertThat(claim(2)).isTrue();
    }

    @Test
    void shouldRefuseAnotherReviewWhenThePoolMaximumLeavesOnePlace() {
        var load = load(8, 2);
        running(load);

        assertThat(claim(2)).isFalse();
    }

    private ReviewJobRepository.PoolLoad load(int learned, @Nullable Integer maximum) {
        var load = mock(ReviewJobRepository.PoolLoad.class);
        when(load.getLearnedLimit()).thenReturn(learned);
        when(load.getMaxConcurrentCalls()).thenReturn(maximum);
        when(pools.measurementRoom(anyInt(), nullable(Integer.class))).thenCallRealMethod();
        when(pools.poolFor(ModelTarget.NONE)).thenReturn(POOL_ID);
        when(jobs.poolLoad(POOL_ID)).thenReturn(Optional.of(load));
        return load;
    }

    private static void running(ReviewJobRepository.PoolLoad load) {
        when(load.getRunning()).thenReturn(1L);
        when(load.getNewestStart()).thenReturn(Instant.now().minusSeconds(120));
    }

    private boolean claim(long workspaceId) {
        var job = RuntimeReviewTestData.job();
        job.setWorkspaceId(workspaceId);
        return admission
                .claim(ModelTarget.NONE, job, new AgentRunFence(job.getRunId(), workspaceId, 1))
                .admitted();
    }
}
