package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultClaimWriter;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewClosure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class RunOutcomesTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final Review review = Review.builder()
            .id(UUID.randomUUID())
            .workspaceId(7)
            .itemId(9)
            .requestedById(51L)
            .kind(ReviewKind.ITEM)
            .origin(ReviewOrigin.REQUEST)
            .audience(ReviewAudience.PERSONAL)
            .build();
    private final ReviewRun run =
            new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), Instant.EPOCH);
    private final ReviewTarget target = new ReviewTarget(run, 5, 6, 9, 13L, "AUTHOR");
    private final ResultClaimWriter claims = mock(ResultClaimWriter.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final RunOutcomes outcomes = new RunOutcomes(
            mock(OwnerScope.class),
            mock(ReviewRunRepository.class),
            mock(ReviewTargetRepository.class),
            mock(ReviewRepository.class),
            practices,
            items,
            mock(FeedbackModeQuery.class),
            claims,
            mock(ReviewClosure.class),
            json,
            events,
            Clock.systemUTC());
    private final RunJudgment evidence = new RunJudgment(Map.of(
            "a",
            new PinnedSources.Entry(
                    "a", "r1", "text", "exact", null, null, null, List.of(), new SourceKind("scm.issue.core"), null)));

    private RunAuthority.Locked selected() {
        var practice = mock(PinnedPractice.class);
        when(practice.reads()).thenReturn(List.of());
        var snapshot = mock(ReviewAssignmentSnapshot.class);
        when(snapshot.practice()).thenReturn(practice);
        when(snapshot.version()).thenReturn(new ItemVersion("r1", null));
        when(practices.lockAssignments(7, review.getId()))
                .thenReturn(List.of(ReviewPractice.builder()
                        .practiceId(5)
                        .sealedFeedbackMode(FeedbackMode.AUTOMATIC)
                        .build()));
        when(items.lockAssignment(7, review.getId(), 5, 9))
                .thenReturn(Optional.of(ReviewItem.builder().build()));
        return new RunAuthority.Locked(review, run, List.of(target), Map.of(5L, snapshot), Set.of());
    }

    private ObjectNode answer() {
        var body = (ObjectNode) json.readTree("""
            {"kind":"result","coverage":[{"step":"judge","receipts":[]}],
             "judgment":{"outcome":"MET","summary":"Confirmed","evidence":[{"kind":"observed","statement":"Exact",
             "quotes":[{"source":"a","revision":"r1","from":1,"to":1,"quote":"exact"}]}]}}
            """);
        return body.put("target", target.getId().toString());
    }

    @Test
    void shouldKeepAnOfficialResultAndNotifyItsPersonOnceAcrossReplays() {
        var result = Result.builder().id(UUID.randomUUID()).build();
        when(claims.write(eq(7L), eq(review), any(), any(), any(), isNull())).thenReturn(result);
        var locked = selected();
        var body = answer();
        var first = outcomes.close(locked, body, evidence);
        assertThat(first.path("closure").has("readers")).isFalse();
        assertThat(first.path("closure").path("id").asString())
                .isEqualTo(result.getId().toString());
        assertThat(outcomes.close(locked, body, evidence)).isEqualTo(first);
        body.put("kind", "unchecked");
        assertThatThrownBy(() -> outcomes.close(locked, body, evidence)).isInstanceOf(IllegalArgumentException.class);
        verify(claims).write(eq(7L), eq(review), any(), any(), any(), isNull());
        verify(events).publishEvent(new ResultAccepted(7, review.getId(), result.getId(), 13));
        verifyNoMoreInteractions(claims, events);
    }

    @Test
    void shouldKeepATrialInItsReportWithoutPublishingOrWritingAResult() {
        review.setKind(ReviewKind.TRIAL);
        review.setOrigin(ReviewOrigin.TRIAL);
        var reply = outcomes.close(selected(), answer(), evidence);
        assertThat(reply.path("kind").asString()).isEqualTo("trial");
        assertThat(review.getReport()).isNotNull();
        assertThat(target.getResultId()).isNull();
        verifyNoInteractions(events, claims);
    }

    @Test
    void shouldAddressTheVerifiedBoardRequesterOnly() {
        review.setAudience(ReviewAudience.BOARD);
        assertThat(ResultNotificationAccess.recipient(review, null)).isEqualTo(51L);
        review.setRequestedById(null);
        assertThat(ResultNotificationAccess.recipient(review, 13L)).isNull();
    }
}
