package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

class ReviewJobServiceTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"ITEM,true", "ITEM,false", "SCAN,false"})
    void shouldFreezeOnlyTheAvailableFeedbackModelForPrograms(ReviewKind kind, boolean available) {
        var jobs = mock(ReviewJobRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var policy = mock(ReviewMemberAiPolicy.class);
        var models = mock(RunModelAdmission.class);
        var runs = mock(AgentRuns.class);
        var assigned = RuntimeReviewTestData.assignment(null, null, new ReviewMethod(1, "b".repeat(64), List.of()));
        var review = RuntimeReviewTestData.review(kind, assigned);
        when(runs.enqueue(anyLong(), any(), any(), any(), any())).thenReturn(new AgentRunRef(UUID.randomUUID(), 1));
        when(assignments.load(any())).thenReturn(List.of(assigned));
        when(policy.permitsReview(any(), eq(List.of(assigned)))).thenReturn(true);
        when(policy.permitsSharedWork(1, review.id())).thenReturn(true);
        var methods = mock(ReviewMethodVerifier.class);
        var feedback = RuntimeReviewTestData.job().getConfigSnapshot();
        if (available) {
            var route = mock(ModelRoute.class);
            var frozen = mock(FrozenRunModel.class);
            when(policy.route(any(ReviewJob.class), eq(List.of(assigned)))).thenReturn(Optional.of(route));
            when(methods.freezeIfAvailable(route)).thenReturn(mock(FrozenModel.class));
            when(models.freeze(route)).thenReturn(frozen);
            when(frozen.json()).thenReturn(feedback);
        }
        var service = new ReviewJobService(
                jobs,
                mock(ReviewWriteGuard.class),
                assignments,
                mock(ReviewAssignmentStore.class),
                policy,
                models,
                methods,
                runs);
        service.enqueue(review, 2, List.of(assigned.id()));
        var saved = ArgumentCaptor.forClass(ReviewJob.class);
        verify(jobs).saveAndFlush(saved.capture());
        var snapshot = saved.getValue().getConfigSnapshot();
        assertThat(ReviewJob.withoutModel(snapshot)).isTrue();
        if (kind == ReviewKind.SCAN) verify(policy, never()).route(any(ReviewJob.class), any());
        if (available)
            assertThat(ReviewJob.feedbackConfig(snapshot)).isNotNull().isEqualTo(feedback);
        else {
            assertThat(ReviewJob.feedbackConfig(snapshot)).isNull();
            verifyNoInteractions(models);
        }
    }

    @Test
    void shouldReturnAnExistingActiveInvocationForAnIdenticalAssignmentSet() {
        var jobs = mock(ReviewJobRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var store = mock(ReviewAssignmentStore.class);
        var policy = mock(ReviewMemberAiPolicy.class);
        var models = mock(RunModelAdmission.class);
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, assigned);
        var job = RuntimeReviewTestData.job();
        when(jobs.findByReviewIdAndWorkspaceIdAndStatusIn(any(), any(Long.class), any()))
                .thenReturn(Optional.of(job));
        var service = new ReviewJobService(
                jobs,
                mock(ReviewWriteGuard.class),
                assignments,
                store,
                policy,
                models,
                mock(ReviewMethodVerifier.class),
                mock(AgentRuns.class));
        assertThat(service.enqueue(review, 2, List.of(assigned.id()))).isEqualTo(job.getId());
        verifyNoInteractions(policy, models, assignments);
    }

    @Test
    void shouldRejectASecondItemWhileTheReviewHasAnActiveInvocation() {
        var jobs = mock(ReviewJobRepository.class);
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, assigned);
        when(jobs.findByReviewIdAndWorkspaceIdAndStatusIn(any(), any(Long.class), any()))
                .thenReturn(Optional.of(RuntimeReviewTestData.job()));
        var service = new ReviewJobService(
                jobs,
                mock(ReviewWriteGuard.class),
                mock(ReviewJobAssignments.class),
                mock(ReviewAssignmentStore.class),
                mock(ReviewMemberAiPolicy.class),
                mock(RunModelAdmission.class),
                mock(ReviewMethodVerifier.class),
                mock(AgentRuns.class));
        var other = new ReviewAssignmentId(review.id(), 31, 7);
        assertThatThrownBy(() -> service.enqueue(review, 7, List.of(other)))
                .isInstanceOf(ReviewJobStateConflictException.class);
    }

    @Test
    void shouldRejectAnEmptyInvocationBeforeTouchingTheQueue() {
        var jobs = mock(ReviewJobRepository.class);
        var service = new ReviewJobService(
                jobs,
                mock(ReviewWriteGuard.class),
                mock(ReviewJobAssignments.class),
                mock(ReviewAssignmentStore.class),
                mock(ReviewMemberAiPolicy.class),
                mock(RunModelAdmission.class),
                mock(ReviewMethodVerifier.class),
                mock(AgentRuns.class));
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(null, null));
        assertThatThrownBy(() -> service.enqueue(review, 2, List.of())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jobs);
    }
}
