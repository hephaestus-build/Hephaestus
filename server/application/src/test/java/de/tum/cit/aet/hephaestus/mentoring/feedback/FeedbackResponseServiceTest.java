package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
            new FeedbackResponseMeters(meters),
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
                            .createdAt(now)
                            .build());
                    return null;
                })
                .when(responses)
                .append(
                        any(),
                        eq(1L),
                        any(),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class),
                        anyBoolean());
        when(responses.findByIdAndWorkspaceId(any(), eq(1L))).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(current.currentDeveloperIdElseThrow()).thenReturn(2L);
    }

    void shown(@Nullable Instant at) {
        var row = Feedback.builder()
                .id(id)
                .developerId(2)
                .state(FeedbackState.UNCONFIRMED)
                .deliveredAt(at)
                .build();
        when(feedback.findShown(id, 1)).thenReturn(Optional.of(row));
        when(feedback.lockByIdAndWorkspaceId(id, 1)).thenReturn(Optional.of(row));
    }

    @Test
    void shouldGroupDisagreementAndNonApplicableAnswersUnderOneLabel() {
        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE).counters())
                .extracting(counter -> counter.getId().getTag("resolution"))
                .containsExactlyInAnyOrder("addressed", "other");
        shown(now);
        service.respond(1, id, 2, FeedbackResolution.DISAGREE, null, null);
        service.respond(1, id, 2, FeedbackResolution.NOT_APPLICABLE, null, null);
        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE)
                        .tag("resolution", "other")
                        .counter()
                        .count())
                .isEqualTo(2);
        assertThat(meters.find(FeedbackMetrics.FEEDBACK_RESPONSE)
                        .tag("resolution", "disagree")
                        .counters())
                .isEmpty();
    }

    @Test
    void shouldAllowAResponseToAConfirmedSiblingDespiteOtherUnknownVisibility() {
        shown(now);
        var response = service.respond(
                1,
                id,
                2,
                FeedbackResolution.DISAGREE,
                FeedbackUsefulness.UNHELPFUL,
                "The test is in the companion change.");
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        assertThat(response.createdAt()).isEqualTo(now);
        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE)
                        .tag("resolution", "other")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCountAResolutionOnceAndNotItsLaterComment() {
        shown(now);
        when(responses.findCurrent(1, id))
                .thenReturn(Optional.of(FeedbackResponse.builder()
                        .resolution(FeedbackResolution.ADDRESSED)
                        .comment("first")
                        .build()));
        service.respond(1, id, 2, FeedbackResolution.ADDRESSED, null, "second");
        service.respond(1, id, 2, null, FeedbackUsefulness.HELPFUL, null);

        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE).counters().stream()
                        .mapToDouble(Counter::count)
                        .sum())
                .isZero();
    }

    @Test
    void shouldHideUnknownOrOtherDevelopersFeedback() {
        shown(null);
        assertThatThrownBy(() -> service.respond(1, id, 2, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(EntityNotFoundException.class);
        shown(now);
        assertThatThrownBy(() -> service.respond(1, id, 3, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAResponseDuringAccountErasure() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThatThrownBy(() -> service.respond(1, id, 2, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(ResponseStatusException.class);
        verify(responses, never()).findByIdAndWorkspaceId(any(), anyLong());
    }

    @Test
    void shouldSaveADisagreementWithoutAnExplanation() {
        shown(now);
        var response = service.respond(1, id, 2, FeedbackResolution.DISAGREE, null, null);
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        assertThat(response.comment()).isNull();
        verify(responses).append(any(), eq(1L), eq(id), eq("DISAGREE"), isNull(), isNull(), eq(false));
    }

    @Test
    void shouldOpenAnAnswerToAdminsOnlyWhenEachOfItsPagesSaidSo() {
        shown(now);
        var shownAnswer = UUID.randomUUID();
        var closed = FeedbackResponse.builder()
                .id(shownAnswer)
                .usefulness(FeedbackUsefulness.HELPFUL)
                .comment("only for me");
        when(responses.findCurrent(1, id)).thenReturn(Optional.of(closed.build()));
        rate("only for me", true, shownAnswer);
        rate("a new note", true, shownAnswer);
        verify(responses).append(any(), eq(1L), eq(id), isNull(), eq("UNHELPFUL"), eq("only for me"), eq(false));
        verify(responses).append(any(), eq(1L), eq(id), isNull(), eq("UNHELPFUL"), eq("a new note"), eq(false));

        when(responses.findCurrent(1, id))
                .thenReturn(Optional.of(FeedbackResponse.builder().build()));
        rate("after a clear", true, null);
        verify(responses).append(any(), eq(1L), eq(id), isNull(), eq("UNHELPFUL"), eq("after a clear"), eq(true));

        when(responses.findCurrent(1, id))
                .thenReturn(Optional.of(closed.adminsMayRead(true).build()));
        rate("an edit", true, shownAnswer);
        verify(responses).append(any(), eq(1L), eq(id), isNull(), eq("UNHELPFUL"), eq("an edit"), eq(true));
        rate("an edit without the mark", null, null);
        verify(responses)
                .append(any(), eq(1L), eq(id), isNull(), eq("UNHELPFUL"), eq("an edit without the mark"), eq(false));
    }

    private void rate(String comment, @Nullable Boolean adminsMayRead, @Nullable UUID replacesId) {
        service.respond(
                1,
                id,
                2,
                new FeedbackResponseRequestDTO(
                        FeedbackUsefulness.UNHELPFUL, null, comment, null, adminsMayRead, replacesId));
    }

    @Test
    void shouldAppendACompleteClearWithoutDeletingHistory() {
        shown(now);
        var workspace = new WorkspaceContext(1L, "w", "Workspace", null, null, Set.of());
        var cleared = service.deleteResponse(workspace, id);
        assertThat(cleared.resolution()).isNull();
        assertThat(cleared.usefulness()).isNull();
        assertThat(cleared.createdAt()).isEqualTo(now);
        verify(responses).append(any(), eq(1L), eq(id), isNull(), isNull(), isNull(), eq(false));
    }

    @Test
    void shouldRejectResponsesAfterWithdrawal() {
        shown(now);
        when(visibility.withdrawn(1, id)).thenReturn(true);
        assertThatThrownBy(() -> service.respond(1, id, 2, FeedbackResolution.ADDRESSED, null, null))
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
