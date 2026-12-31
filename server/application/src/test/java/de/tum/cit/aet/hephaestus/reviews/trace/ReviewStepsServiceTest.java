package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO.ContentState;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.OpenWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewStepsServiceTest extends BaseUnitTest {
    /** The time of the answer and a read that fails would also say that there are steps. */
    @Test
    void shouldKeepTheCallsAboutSeveralPeopleOutOfTheReadOfOnePerson() {
        var id = UUID.randomUUID();
        var people = mock(ReviewItemRepository.class);
        when(people.multiplePeople(1L, id)).thenReturn(true);
        var own = mock(OwnItemTraceQueryService.class);
        var page = page(ReviewStatus.PARTIAL, List.of("shown"), Map.of("shown", ReviewPracticeStage.DONE));
        when(own.followed(1L, 3L, id)).thenReturn(page);
        var steps = mock(ReviewStepQuery.class);
        var service = new ReviewStepsService(
                mock(RunHistory.class),
                mock(ReviewSummaryQueryService.class),
                steps,
                people,
                mock(ResultSourceAuthorization.class),
                own,
                developer(),
                mock(PrivateFeedbackCalls.class),
                mock(SavedTrialInputs.class),
                mock(WorkReadAccess.class),
                mock(OpenWork.class));
        var hidden = new ReviewCallsDTO(id, ReviewContentState.HIDDEN, List.of(), List.of());
        assertThat(service.ofOwnReview(1L, 3L, id)).isEqualTo(hidden);
        verify(steps).feedback(1L, id, null, 2L);
    }

    @Test
    void shouldNotReadTheStepsOfAPersonalReview() {
        var id = UUID.randomUUID();
        var review = mock(Review.class);
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        var reviews = mock(ReviewSummaryQueryService.class);
        when(reviews.requireForTrialReader(1L, id, 2L)).thenReturn(review);
        var steps = mock(ReviewStepQuery.class);
        var service = new ReviewStepsService(
                mock(RunHistory.class),
                reviews,
                steps,
                mock(ReviewItemRepository.class),
                mock(ResultSourceAuthorization.class),
                mock(OwnItemTraceQueryService.class),
                mock(CurrentDeveloperLookup.class),
                mock(PrivateFeedbackCalls.class),
                mock(SavedTrialInputs.class),
                mock(WorkReadAccess.class),
                mock(OpenWork.class));

        assertThat(service.ofReview(1L, id, 2L))
                .isEqualTo(new ReviewCallsDTO(id, ReviewContentState.HIDDEN, List.of(), List.of()));
        assertThatThrownBy(() -> service.one(1L, id, UUID.randomUUID(), 2L))
                .isInstanceOf(EntityNotFoundException.class);
        verifyNoInteractions(steps);
    }

    @Test
    void shouldHideTheLabelAndAnswerWhenTheReaderCannotOpenTheCopy() {
        var id = UUID.randomUUID();
        var call = UUID.randomUUID();
        var review = mock(Review.class);
        when(review.getId()).thenReturn(id);
        when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        var reviews = mock(ReviewSummaryQueryService.class);
        when(reviews.requireForTrialReader(1L, id, 2L)).thenReturn(review);
        var steps = mock(ReviewStepQuery.class);
        var content = new JsonMapper()
                .createObjectNode()
                .put("label", "A private label")
                .put("answer", "A private answer");
        var kept = kept(call, UUID.randomUUID(), content);
        when(steps.ofReview(1L, id)).thenReturn(List.of(kept));
        when(steps.one(1L, id, call)).thenReturn(Optional.of(kept));
        var service = new ReviewStepsService(
                mock(RunHistory.class),
                reviews,
                steps,
                mock(ReviewItemRepository.class),
                mock(ResultSourceAuthorization.class),
                mock(OwnItemTraceQueryService.class),
                mock(CurrentDeveloperLookup.class),
                mock(PrivateFeedbackCalls.class),
                mock(SavedTrialInputs.class),
                mock(WorkReadAccess.class),
                mock(OpenWork.class));

        var opened = service.one(1L, id, call, 2L);
        assertThat(opened.call().contentState()).isEqualTo(ContentState.HIDDEN);
        assertThat(opened.call().label()).isNull();
        assertThat(opened.call().key()).isNull();
        assertThat(opened.call().attempt()).isNull();
        assertThat(opened.call().modelCalls()).isNull();
        assertThat(opened.answer()).isNull();
        assertThat(service.ofReview(1L, id, 2L).calls()).containsExactly(opened.call());
    }

    /** The work of a trial can link issues that a reader of the work cannot open, and the work itself can close. */
    @ParameterizedTest
    @CsvSource({"true, true", "false, true", "true, false"})
    void shouldShowTheContentsOfATrialOnlyToAReaderWhoMayReadAllThatItQuotes(boolean quotes, boolean opens) {
        var id = UUID.randomUUID();
        var call = UUID.randomUUID();
        var job = UUID.randomUUID();
        var review = mock(Review.class);
        // A refused reader never reaches these. They stay, so that a missing refusal shows the contents.
        lenient().when(review.getId()).thenReturn(id);
        lenient().when(review.getItemId()).thenReturn(3L);
        when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        when(review.getOrigin()).thenReturn(ReviewOrigin.TRIAL);
        var reviews = mock(ReviewSummaryQueryService.class);
        when(reviews.requireForTrialReader(1L, id, 2L)).thenReturn(review);
        var steps = mock(ReviewStepQuery.class);
        var kept = kept(call, job, new JsonMapper().createObjectNode().put("answer", "Words of a linked issue"));
        when(steps.ofReview(1L, id)).thenReturn(List.of(kept));
        when(steps.one(1L, id, call)).thenReturn(Optional.of(kept));
        var sources = mock(ResultSourceAuthorization.class);
        lenient()
                .when(sources.permitsJobs(1L, id, 3L, Set.of(job), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of(job));
        var access = mock(WorkReadAccess.class);
        when(access.permitsTrialQuotes(review, 2L)).thenReturn(quotes);
        var work = mock(OpenWork.class);
        lenient().when(work.opens(eq(1L), any(), eq(3L))).thenReturn(opens);
        var service = new ReviewStepsService(
                mock(RunHistory.class),
                reviews,
                steps,
                mock(ReviewItemRepository.class),
                sources,
                mock(OwnItemTraceQueryService.class),
                mock(CurrentDeveloperLookup.class),
                mock(PrivateFeedbackCalls.class),
                mock(SavedTrialInputs.class),
                access,
                work);
        var token = Jwt.withTokenValue("test")
                .header("alg", "ES256")
                .subject("2")
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
        try {
            boolean shown = quotes && opens;
            var state = shown ? ContentState.KEPT : ContentState.HIDDEN;
            var opened = service.one(1L, id, call, 2L);
            assertThat(opened.call().contentState()).isEqualTo(state);
            assertThat(opened.answer() != null).isEqualTo(shown);
            assertThat(service.ofReview(1L, id, 2L).calls())
                    .singleElement()
                    .satisfies(row -> assertThat(row.contentState()).isEqualTo(state));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void shouldLeaveOutThePracticesWhoseResultThePersonDoesNotSee() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var page = page(
                ReviewStatus.PARTIAL,
                List.of("shown"),
                Map.of(
                        "shown", ReviewPracticeStage.DONE,
                        "result-not-shown", ReviewPracticeStage.DONE,
                        "withheld", ReviewPracticeStage.WITHHELD,
                        "failed", ReviewPracticeStage.FAILED));
        when(own.followed(1L, 3L, id)).thenReturn(page);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).calls()).hasSize(1);
        verify(steps).ofPractices(1L, id, Set.of("shown", "failed"));
    }

    @Test
    void shouldKeepTheStepsOfAPracticeThatIsDoneWhileTheReviewRuns() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var page = page(ReviewStatus.RUNNING, List.of(), Map.of("done", ReviewPracticeStage.DONE));
        when(own.followed(1L, 3L, id)).thenReturn(page);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).calls()).hasSize(1);
        verify(steps).ofPractices(1L, id, Set.of("done"));
    }

    @Test
    void shouldShowNoStepOnceAPracticeWasWithheldDuringTheRead() {
        var steps = mock(ReviewStepQuery.class);
        var own = mock(OwnItemTraceQueryService.class);
        var id = UUID.randomUUID();
        when(steps.ofPractices(eq(1L), eq(id), any())).thenReturn(List.of(step()));
        var before = page(ReviewStatus.RUNNING, List.of(), Map.of("one", ReviewPracticeStage.RUNNING));
        var after = page(ReviewStatus.RUNNING, List.of(), Map.of("one", ReviewPracticeStage.WITHHELD));
        when(own.followed(1L, 3L, id)).thenReturn(before, after);

        assertThat(own(steps, own).ofOwnReview(1L, 3L, id).calls()).isEmpty();
    }

    @Test
    void shouldHideTheReadersPrivateWordsWhenTheCallCannotBeRead() {
        var reviewId = UUID.randomUUID();
        var jobId = UUID.randomUUID();
        var callId = UUID.randomUUID();
        var content = new JsonMapper().createObjectNode().put("label", "Earlier private text");
        var call = new ReviewStepView(
                callId,
                jobId,
                "a".repeat(64),
                0,
                null,
                ReviewStepKind.AGENT,
                List.of(),
                null,
                ReviewStepView.Model.STRONG,
                null,
                ReviewStepView.Effort.MEDIUM,
                ReviewStepView.State.SUCCEEDED,
                Instant.now(),
                Instant.now(),
                Instant.now(),
                1,
                0,
                0,
                0,
                null,
                0,
                null,
                content,
                true,
                true);
        var steps = mock(ReviewStepQuery.class);
        when(steps.feedback(1L, reviewId, null, 2L)).thenReturn(List.of(call));
        when(steps.feedback(1L, reviewId, callId, 2L)).thenReturn(List.of(call));
        var own = mock(OwnItemTraceQueryService.class);
        when(own.followed(1L, 3L, reviewId)).thenReturn(page(ReviewStatus.RUNNING, List.of(), Map.of()));
        var privateCalls = mock(PrivateFeedbackCalls.class);
        when(privateCalls.readable(1L, 2L, List.of(callId))).thenReturn(Set.of());
        var service = new ReviewStepsService(
                mock(RunHistory.class),
                mock(ReviewSummaryQueryService.class),
                steps,
                mock(ReviewItemRepository.class),
                mock(ResultSourceAuthorization.class),
                own,
                developer(),
                privateCalls,
                mock(SavedTrialInputs.class),
                mock(WorkReadAccess.class),
                mock(OpenWork.class));

        assertThat(service.ofOwnReview(1L, 3L, reviewId).calls())
                .singleElement()
                .satisfies(shown -> {
                    assertThat(shown.contentState()).isEqualTo(ContentState.HIDDEN);
                    assertThat(shown.label()).isNull();
                });
        assertThatThrownBy(() -> service.oneOwn(1L, 3L, reviewId, callId)).isInstanceOf(EntityNotFoundException.class);
    }

    private static ReviewStepView kept(UUID call, UUID job, JsonNode content) {
        return new ReviewStepView(
                call,
                job,
                "a".repeat(64),
                1,
                null,
                ReviewStepKind.WORKFLOW,
                List.of(),
                null,
                null,
                null,
                null,
                ReviewStepView.State.SUCCEEDED,
                Instant.now(),
                Instant.now(),
                Instant.now(),
                0,
                0,
                0,
                0,
                null,
                0,
                null,
                content,
                false,
                true);
    }

    private static ReviewStepView step() {
        return new ReviewStepView(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "a".repeat(64),
                0,
                null,
                ReviewStepKind.WORKFLOW,
                List.of(),
                null,
                null,
                null,
                null,
                ReviewStepView.State.RUNNING,
                Instant.now(),
                null,
                null,
                0,
                0,
                0,
                0,
                null,
                0,
                null,
                null,
                false,
                false);
    }

    private static CurrentDeveloperLookup developer() {
        var developer = mock(CurrentDeveloperLookup.class);
        when(developer.currentDeveloperIdElseThrow()).thenReturn(2L);
        return developer;
    }

    private static ReviewStepsService own(ReviewStepQuery steps, OwnItemTraceQueryService own) {
        return new ReviewStepsService(
                mock(RunHistory.class),
                mock(ReviewSummaryQueryService.class),
                steps,
                mock(ReviewItemRepository.class),
                mock(ResultSourceAuthorization.class),
                own,
                developer(),
                mock(PrivateFeedbackCalls.class),
                mock(SavedTrialInputs.class),
                mock(WorkReadAccess.class),
                mock(OpenWork.class));
    }

    private static FollowedItemTraceDTO page(
            ReviewStatus status, List<String> answered, Map<String, ReviewPracticeStage> practices) {
        var results = answered.stream()
                .map(slug -> {
                    var result = mock(ResultListDTO.class);
                    when(result.practiceSlug()).thenReturn(slug);
                    return result;
                })
                .toList();
        var rows = practices.entrySet().stream()
                .map(row -> new ReviewLivePracticeDTO(row.getKey(), row.getKey(), row.getValue(), null, null, null))
                .toList();
        return new FollowedItemTraceDTO(
                mock(ItemRefDTO.class),
                mock(ReviewRefDTO.class),
                List.of(),
                results,
                new ReviewLiveDTO(status, false, null, rows, null),
                List.of(),
                List.of());
    }
}
