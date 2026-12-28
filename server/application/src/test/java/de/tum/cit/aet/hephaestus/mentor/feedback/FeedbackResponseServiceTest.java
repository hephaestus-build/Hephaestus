package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackResponseServiceTest {

    final FeedbackRepository feedback = mock(FeedbackRepository.class);
    final FeedbackResponseRepository responses = mock(FeedbackResponseRepository.class);
    final FeedbackVisibilityService visibility = mock(FeedbackVisibilityService.class);
    final CurrentDeveloperLookup current = mock(CurrentDeveloperLookup.class);
    final Removals removals = mock(Removals.class);
    final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final FeedbackResponseService service = new FeedbackResponseService(
            responses,
            feedback,
            visibility,
            current,
            removals,
            new PracticeTrustMeters(meters),
            mock(CommentRemoval.class));
    final UUID id = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.CONTENT)))
                .thenReturn(true);
        var stored = new AtomicReference<@Nullable FeedbackResponse>();
        doAnswer(call -> {
                    String resolution = call.getArgument(3);
                    String usefulness = call.getArgument(4);
                    stored.set(FeedbackResponse.builder()
                            .id(call.getArgument(0))
                            .workspaceId(call.getArgument(1))
                            .feedbackId(call.getArgument(2))
                            .resolution(resolution == null ? null : FeedbackResolution.valueOf(resolution))
                            .usefulness(usefulness == null ? null : FeedbackUsefulness.valueOf(usefulness))
                            .comment(call.getArgument(5))
                            .answerId(call.getArgument(6))
                            .answeredAt(Boolean.TRUE.equals(call.getArgument(8)) ? now : call.getArgument(7))
                            .ratedAt(Boolean.TRUE.equals(call.getArgument(10)) ? now : call.getArgument(9))
                            .ratingNote(call.getArgument(11))
                            .createdAt(now)
                            .build());
                    return null;
                })
                .when(responses)
                .appendActs(
                        any(),
                        eq(1L),
                        any(),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(UUID.class),
                        nullable(Instant.class),
                        anyBoolean(),
                        nullable(Instant.class),
                        anyBoolean(),
                        nullable(String.class));
        when(responses.findCurrent(1, id)).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(responses.findByIdAndWorkspaceId(any(), eq(1L))).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(current.currentDeveloperIdElseThrow()).thenReturn(2L);
    }

    void shown(@Nullable Instant at) {
        when(feedback.lockShownState(1, 2, id))
                .thenReturn(at == null ? Optional.empty() : Optional.of(FeedbackState.UNCONFIRMED.name()));
    }

    @Test
    void shouldAllowAResponseToAConfirmedSiblingDespiteOtherUnknownVisibility() {
        shown(now);
        var response = service.answer(1, id, 2, FeedbackResolution.DISAGREE, "The test is in the companion change.");
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        assertThat(response.createdAt()).isEqualTo(now);
        assertThat(meters.get(PracticeMetrics.FEEDBACK_RESPONSE)
                        .tag("resolution", "other")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCountAResolutionOnceAndNotItsLaterComment() {
        shown(now);
        Mockito.doReturn(Optional.of(FeedbackResponse.builder()
                        .resolution(FeedbackResolution.ADDRESSED)
                        .comment("first")
                        .build()))
                .when(responses)
                .findCurrent(1, id);
        service.answer(1, id, 2, FeedbackResolution.ADDRESSED, "second");
        service.rate(
                new WorkspaceContext(1L, "w", "Workspace", null, null, Set.of()), id, FeedbackUsefulness.HELPFUL, null);

        assertThat(meters.get(PracticeMetrics.FEEDBACK_RESPONSE).counters().stream()
                        .mapToDouble(Counter::count)
                        .sum())
                .isZero();
    }

    @Test
    void shouldHideUnknownOrOtherDevelopersFeedback() {
        shown(null);
        assertThatThrownBy(() -> service.answer(1, id, 2, FeedbackResolution.ADDRESSED, null))
                .isInstanceOf(EntityNotFoundException.class);
        shown(now);
        assertThatThrownBy(() -> service.answer(1, id, 3, FeedbackResolution.ADDRESSED, null))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAResponseDuringAccountErasure() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThatThrownBy(() -> service.answer(1, id, 2, FeedbackResolution.ADDRESSED, null))
                .isInstanceOf(ResponseStatusException.class);
        verify(responses, never()).findByIdAndWorkspaceId(any(), anyLong());
    }

    @Test
    void shouldSaveADisagreementWithoutAnExplanation() {
        shown(now);
        var response = service.answer(1, id, 2, FeedbackResolution.DISAGREE, null);
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        assertThat(response.comment()).isNull();
        assertThat(response.answerId()).isNotNull();
    }

    @Test
    void shouldKeepTheRatingNoteSeparateFromADisagreementWithoutANote() {
        shown(now);
        var workspace = new WorkspaceContext(1L, "w", "Workspace", null, null, Set.of());
        service.rate(workspace, id, FeedbackUsefulness.UNHELPFUL, "Too long");
        var answer = service.answer(1, id, 2, FeedbackResolution.DISAGREE, null);
        assertThat(answer.comment()).isNull();
        assertThat(answer.ratingNote()).isEqualTo("Too long");

        var undone = service.undo(workspace, id, Objects.requireNonNull(answer.answerId()));
        assertThat(undone.resolution()).isNull();
        assertThat(undone.comment()).isNull();
        assertThat(undone.usefulness()).isEqualTo(FeedbackUsefulness.UNHELPFUL);
        assertThat(undone.ratingNote()).isEqualTo("Too long");
    }

    @Test
    void shouldRejectResponsesAfterWithdrawal() {
        shown(now);
        when(visibility.withdrawn(1, id)).thenReturn(true);
        assertThatThrownBy(() -> service.answer(1, id, 2, FeedbackResolution.ADDRESSED, null))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldLeaveEveryMissingFieldOffTheWire() {
        // As the server's own mapper: a null property is left out.
        var mapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        var json = mapper.valueToTree(FeedbackResponseDTO.empty());
        assertThat(json.propertyNames()).isEmpty();
    }
}
