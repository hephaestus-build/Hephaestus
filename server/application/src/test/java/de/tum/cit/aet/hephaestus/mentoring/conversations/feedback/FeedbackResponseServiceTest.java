package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackResponseServiceTest {

    final DeliveredFeedback feedback = mock(DeliveredFeedback.class);
    final FeedbackResponseRepository responses = mock(FeedbackResponseRepository.class);

    /** One person and one Finding. */
    private static final class OpenDispute implements FindingDisputes {
        private final List<@Nullable String> opened = new ArrayList<>();
        private @Nullable Said said;

        @Override
        public void open(long workspaceId, long accountId, UUID findingVersion, @Nullable String reason) {
            if (said != null) return;
            opened.add(reason);
            said = new Said(Instant.EPOCH, reason);
        }

        @Override
        public void takeBack(long workspaceId, long accountId, UUID findingVersion) {
            said = null;
        }

        @Override
        public Map<UUID, Said> of(long workspaceId, long accountId, Collection<UUID> findingVersions) {
            return said == null ? Map.of() : Map.of(findingVersions.iterator().next(), said);
        }
    }

    private final OpenDispute disputes = new OpenDispute();
    final Removals removals = mock(Removals.class);
    final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final FeedbackResponseService service = new FeedbackResponseService(
            responses,
            disputes,
            feedback,
            mock(PersonDataCopyFence.class),
            removals,
            new FeedbackResponseMeters(meters),
            TransactionOperations.withoutTransaction());

    final UUID id = UUID.randomUUID();

    @BeforeEach
    void setup() {
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.CONTENT)))
                .thenReturn(true);
        doAnswer(call -> {
                    current(new CurrentResponse(
                            id,
                            call.getArgument(0),
                            call.getArgument(6),
                            call.getArgument(7),
                            call.getArgument(8),
                            now));
                    return null;
                })
                .when(responses)
                .append(
                        any(),
                        eq(1L),
                        eq(2L),
                        isNull(),
                        nullable(String.class),
                        nullable(UUID.class),
                        nullable(String.class),
                        nullable(String.class),
                        nullable(String.class));
    }

    void current(CurrentResponse row) {
        when(responses.findCurrent(1, id)).thenReturn(Optional.of(row));
        when(responses.findCurrent(1, List.of(id))).thenReturn(List.of(row));
    }

    CurrentResponse answer(
            UUID answer, @Nullable String resolution, @Nullable String usefulness, @Nullable String comment) {
        return new CurrentResponse(id, answer, resolution, usefulness, comment, now);
    }

    void shown(@Nullable Instant at) {
        var card = mock(DeliveredFeedback.Card.class);
        when(card.id()).thenReturn(id);
        when(feedback.read(1, 2)).thenReturn(at == null ? List.of() : List.of(card));
    }

    private FeedbackResponseDTO respond(
            long person,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        // The page names the answer that it shows.
        var shown = responses.findCurrent(1, List.of(id)).stream()
                .filter(answer -> !answer.cleared())
                .map(CurrentResponse::id)
                .findFirst()
                .orElse(null);
        return service.respond(
                1, id, person, new FeedbackResponseRequestDTO(usefulness, resolution, comment, null, shown));
    }

    @Test
    void shouldGroupDisagreementAndNonApplicableAnswersUnderOneLabel() {
        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE).counters())
                .extracting(counter -> counter.getId().getTag("resolution"))
                .containsExactlyInAnyOrder("addressed", "other");
        shown(now);
        respond(2, FeedbackResolution.DISAGREE, null, null);
        respond(2, FeedbackResolution.NOT_APPLICABLE, null, null);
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
    void shouldOpenADisputeForADisagreementAndKeepTheRatingWithTheAnswer() {
        shown(now);
        var response = respond(
                2, FeedbackResolution.DISAGREE, FeedbackUsefulness.UNHELPFUL, "The test is in the companion change.");
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        assertThat(response.comment()).isEqualTo("The test is in the companion change.");
        assertThat(response.usefulness()).isEqualTo(FeedbackUsefulness.UNHELPFUL);
        assertThat(disputes.opened).containsExactly("The test is in the companion change.");
        verify(responses)
                .append(any(), eq(1L), eq(2L), isNull(), isNull(), eq(id), isNull(), eq("UNHELPFUL"), isNull());
        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE)
                        .tag("resolution", "other")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCountAResolutionOnceAndNotItsLaterComment() {
        shown(now);
        current(answer(UUID.randomUUID(), "ADDRESSED", null, "first"));
        respond(2, FeedbackResolution.ADDRESSED, null, "second");
        respond(2, null, FeedbackUsefulness.HELPFUL, null);

        assertThat(meters.get(FeedbackMetrics.FEEDBACK_RESPONSE).counters().stream()
                        .mapToDouble(Counter::count)
                        .sum())
                .isZero();
    }

    @Test
    void shouldHideUnknownOrOtherDevelopersFeedback() {
        shown(null);
        assertThatThrownBy(() -> respond(2, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(EntityNotFoundException.class);
        shown(now);
        assertThatThrownBy(() -> respond(3, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAResponseDuringAccountErasure() {
        shown(now);
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThatThrownBy(() -> respond(2, null, FeedbackUsefulness.HELPFUL, null))
                .isInstanceOf(ResponseStatusException.class);
        verify(responses, never()).append(any(), anyLong(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldReplaceADisputeWithAnotherReasonAndTakeItBackWithTheNextAnswer() {
        shown(now);
        assertThat(respond(2, FeedbackResolution.DISAGREE, null, null).comment())
                .isNull();
        respond(2, FeedbackResolution.DISAGREE, null, null);
        respond(2, FeedbackResolution.DISAGREE, null, "It is tested elsewhere.");
        assertThat(disputes.opened).containsExactly(null, "It is tested elsewhere.");
        assertThat(service.current(1, id, 2).resolution()).isEqualTo(FeedbackResolution.DISAGREE);
        verify(responses, never()).append(any(), anyLong(), anyLong(), any(), any(), any(), any(), any(), any());

        assertThat(respond(2, FeedbackResolution.ADDRESSED, null, null).resolution())
                .isEqualTo(FeedbackResolution.ADDRESSED);
        assertThat(disputes.said).isNull();

        respond(2, FeedbackResolution.DISAGREE, null, null);
        assertThat(service.clear(1, id, 2).resolution()).isNull();
        assertThat(disputes.said).isNull();
    }

    @Test
    void shouldRefuseAChangeOfAnAnswerThatThePageDidNotShow() {
        shown(now);
        var first = answer(UUID.randomUUID(), null, "HELPFUL", "first");
        current(first);
        for (var shownAnswer : Arrays.asList(null, UUID.randomUUID()))
            assertThatThrownBy(() -> rate("second", shownAnswer))
                    .isInstanceOfSatisfying(
                            ErrorResponseException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(service.current(1, id, 2).comment()).isEqualTo("first");

        rate("second", first.id());
        // A retry names the answer that it replaced.
        rate("second", first.id());
        assertThat(service.current(1, id, 2).comment()).isEqualTo("second");

        current(answer(UUID.randomUUID(), null, null, null));
        rate("after a clear", null);
        assertThat(service.current(1, id, 2).comment()).isEqualTo("after a clear");
    }

    @Test
    void shouldAnswerTheCommentAndNotOneOfItsFindings() {
        var comment = mock(SessionComments.Comment.class, RETURNS_DEEP_STUBS);
        when(comment.intent().key()).thenReturn("w1");
        var card = mock(DeliveredFeedback.Card.class);
        when(card.id()).thenReturn(id);
        when(card.comment()).thenReturn(comment);
        when(feedback.read(1, 2)).thenReturn(List.of(card));
        respond(2, null, FeedbackUsefulness.HELPFUL, null);
        verify(responses)
                .append(any(), eq(1L), eq(2L), isNull(), eq("w1"), isNull(), isNull(), eq("HELPFUL"), isNull());
    }

    private void rate(String comment, @Nullable UUID replacesId) {
        service.respond(
                1,
                id,
                2,
                new FeedbackResponseRequestDTO(FeedbackUsefulness.UNHELPFUL, null, comment, null, replacesId));
    }

    @Test
    void shouldAppendACompleteClearWithoutDeletingHistory() {
        shown(now);
        current(answer(UUID.randomUUID(), "ADDRESSED", null, null));
        var cleared = service.clear(1, id, 2);
        assertThat(cleared.resolution()).isNull();
        assertThat(cleared.usefulness()).isNull();
        assertThat(cleared.createdAt()).isEqualTo(now);
        verify(responses).append(any(), eq(1L), eq(2L), isNull(), isNull(), eq(id), isNull(), isNull(), isNull());
    }

    @Test
    void shouldRejectResponsesAfterWithdrawal() {
        shown(null);
        assertThatThrownBy(() -> respond(2, FeedbackResolution.ADDRESSED, null, null))
                .isInstanceOf(EntityNotFoundException.class);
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
