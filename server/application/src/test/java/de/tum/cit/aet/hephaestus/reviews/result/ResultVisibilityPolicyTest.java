package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ResultVisibilityPolicyTest {
    private final EvidenceAuthorization authorization = mock(EvidenceAuthorization.class);
    private final ResultMarkRepository marks = mock(ResultMarkRepository.class);
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final ResultSourceAuthorization sources = mock(ResultSourceAuthorization.class);
    private final KnownFreshness freshness = new KnownFreshness();
    private final ResultRepository results = mock(ResultRepository.class);
    private final ResultVisibilityPolicy policy =
            new ResultVisibilityPolicy(authorization, marks, practices, sources, freshness, results);
    private final PracticeFacts practice = ReviewTestData.practice(1, 1, "test-practice");

    @BeforeEach
    void catalog() {
        when(practices.inUseById(ArgumentMatchers.eq(1L), ArgumentMatchers.anySet()))
                .thenReturn(Map.of(practice.id(), practice));
        when(practices.versions(ArgumentMatchers.eq(1L), ArgumentMatchers.anySet()))
                .thenReturn(Map.of(practice.current().id(), practice.current()));
        when(marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(ArgumentMatchers.eq(1L), ArgumentMatchers.any()))
                .thenReturn(List.of());
    }

    @Test
    void forwardsTheActualSourceAuthorizationForCurrentProof() {
        var r = result();
        when(authorization.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(r.getId()));
        assertThat(policy.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(r.getId());
    }

    @Test
    void shouldPermitOnlyTheResultWhoseSourcesAreCurrent() {
        var current = result();
        var stale = result();
        freshness.stale(stale);
        when(authorization.permitsAll(1L, facts(List.of(current)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(current.getId()));

        assertThat(policy.permitsAll(1L, facts(List.of(current, stale)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(current.getId());
    }

    @Test
    void archivedProofIsUnverifiableForNewClaims() {
        var r = result();
        r = resultBuilder(r).evidenceVersion((short) 0).build();
        assertThat(ResultVisibilityPolicy.freshness(
                        r.facts(),
                        practice.current(),
                        practice.current(),
                        Freshness.current(Instant.parse("2026-11-01T10:00:00Z"))))
                .isEqualTo(new Freshness(new ResultValidity.Unverifiable(UnverifiableReason.RECORD_MISSING), null));
        assertThat(policy.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isEmpty();
        assertThat(ResultVisibilityPolicy.freshness(
                                r.facts(),
                                practice.current(),
                                practice.current(),
                                Freshness.lapsed(NoLongerHolds.NEWER_RESULT, null))
                        .currentness())
                .isEqualTo(Currentness.UNVERIFIABLE);
    }

    @Test
    void shouldKeepWhyTheSourcesAreUnverifiableAndWhenTheyWereLastVerified() {
        var r = result();
        var capturedAt = Instant.parse("2026-11-03T14:05:00Z");
        var unreadable = new Freshness(new ResultValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), capturedAt);

        assertThat(ResultVisibilityPolicy.freshness(r.facts(), practice.current(), practice.current(), unreadable))
                .isEqualTo(unreadable);
    }

    @ParameterizedTest
    @CsvSource({
        "CURRENT,      false, CURRENT,      ",
        "CURRENT,      true,  STALE,        ",
        "STALE,        false, STALE,        WORK_CHANGED",
        "STALE,        true,  STALE,        WORK_CHANGED",
        "UNVERIFIABLE, false, UNVERIFIABLE, ",
        "UNVERIFIABLE, true,  STALE,        "
    })
    void shouldKeepEachKnownChange(
            Currentness work, boolean changed, Currentness expected, @Nullable NoLongerHolds reason) {
        var r = result();
        var current = practice.current();
        var old = new PracticeVersionFacts(
                1,
                current.id(),
                practice.id(),
                practice.slug(),
                1,
                current.name(),
                current.reviewDigest(),
                current.meaningKey() + 1,
                current.definition());
        var capturedAt = r.getRecordedAt();
        var source = Freshness.compared(work, capturedAt);
        var pin = changed ? old : current;
        var checked = ResultVisibilityPolicy.freshness(r.facts(), pin, current, source);
        assertThat(checked.currentness()).isEqualTo(expected);
        if (expected == Currentness.STALE)
            assertThat(checked.validity()).isEqualTo(new ResultValidity.Old(reason, changed));
        assertThat(checked.capturedAt()).isEqualTo(capturedAt);
        assertThat(ResultVisibilityPolicy.freshness(r.facts(), pin, pin, source))
                .isEqualTo(source);
    }

    @ParameterizedTest
    @EnumSource(NoLongerHolds.class)
    void shouldKeepWhyTheResultLapsedWhenThePracticeAlsoChanged(NoLongerHolds reason) {
        var row = result();
        var pin = practice.current();
        var next = new PracticeVersionFacts(
                1,
                pin.id() + 1,
                practice.id(),
                practice.slug(),
                2,
                pin.name(),
                pin.reviewDigest(),
                pin.meaningKey() + 1,
                pin.definition());
        var checked = ResultVisibilityPolicy.freshness(row.facts(), pin, next, Freshness.lapsed(reason, null));
        assertThat(checked.validity()).isEqualTo(new ResultValidity.Old(reason, true));
    }

    @Test
    void shouldRejectProofWhenThePinBelongsToAnotherPractice() {
        var pin = practice.current();
        var wrongOwner = new PracticeVersionFacts(
                1,
                pin.id(),
                2,
                "other",
                pin.number(),
                pin.name(),
                pin.reviewDigest(),
                pin.meaningKey(),
                pin.definition());
        assertThat(ResultVisibilityPolicy.freshness(result().facts(), wrongOwner, pin, Freshness.current(null)))
                .isEqualTo(Freshness.recordMissing());
    }

    @Test
    void anIncorrectMarkWithholdsCurrentProof() {
        var r = result();
        var mark = ResultMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .resultId(r.getId())
                .kind(ResultMarkKind.INCORRECT)
                .reason("Incorrect attribution")
                .createdAt(r.getRecordedAt())
                .build();
        when(marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(1L, List.of(r.getId())))
                .thenReturn(List.of(mark));
        assertThat(policy.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isEmpty();
    }

    @Test
    void acceptanceDoesNotEraseAuthorizedProof() {
        var r = result();
        var mark = ResultMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .resultId(r.getId())
                .kind(ResultMarkKind.ACCEPTED)
                .reason("Recorded and accepted")
                .createdAt(r.getRecordedAt())
                .build();
        when(marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(1L, List.of(r.getId())))
                .thenReturn(List.of(mark));
        when(authorization.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(r.getId()));
        assertThat(policy.permitsAll(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(r.getId());
    }

    @Test
    void foreignRowsAreNotSentForSourceAuthorization() {
        var r = result();
        r = resultBuilder(r).workspaceId(2).build();
        assertThat(policy.permitsHistory(1L, facts(List.of(r)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isEmpty();
    }

    private Result result() {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(1)
                .practiceVersionId(practice.current().id())
                .itemId(1)
                .outcome(ResultOutcome.MET)
                .summary("The captured work meets this practice.")
                .explanation("The recorded work supports this judgment.")
                .facts(new JsonMapper().createObjectNode())
                .recordedAt(Instant.parse("2026-08-01T00:00:00Z"))
                .build();
    }

    @Test
    void shouldWithholdUnverifiableProofFromHistoricalStandings() {
        var missingSummary = resultBuilder(result()).summary(null).build();
        when(authorization.permitsAll(
                        ArgumentMatchers.eq(1L),
                        ArgumentMatchers.any(),
                        ArgumentMatchers.eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> call.<List<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
        assertThat(policy.permitsAt(
                        1L,
                        facts(List.of(missingSummary)),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                        missingSummary.getRecordedAt().plusSeconds(1)))
                .isEmpty();
    }

    @Test
    void shouldRetainProofAtATimeBeforeANewerResultReplacedItAndTheStandardChanged() {
        var replaced = result();
        var kept = result();
        var rows = facts(List.of(replaced, kept));
        var edge = replaced.getRecordedAt().plusSeconds(1);
        var replacedAt = edge.plusSeconds(1);
        var changedAt = edge.plusSeconds(2);
        long standard = practice.current().meaningKey();
        when(results.findReplacedIdsAt(ArgumentMatchers.eq(1L), ArgumentMatchers.any(), ArgumentMatchers.any()))
                .thenAnswer(call ->
                        call.<Instant>getArgument(2).isBefore(replacedAt) ? List.of() : List.of(replaced.getId()));
        when(practices.meaningKeysAt(1L, Set.of(1L), edge)).thenReturn(Map.of(1L, standard));
        when(practices.meaningKeysAt(1L, Set.of(1L), replacedAt)).thenReturn(Map.of(1L, standard));
        when(practices.meaningKeysAt(1L, Set.of(1L), changedAt)).thenReturn(Map.of(1L, standard + 1));
        when(authorization.permitsAll(
                        ArgumentMatchers.eq(1L),
                        ArgumentMatchers.any(),
                        ArgumentMatchers.eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> call.<List<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));

        assertThat(policy.permitsAt(1L, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, edge))
                .containsExactlyInAnyOrder(replaced.getId(), kept.getId());
        assertThat(policy.permitsAt(1L, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, replacedAt))
                .containsExactly(kept.getId());
        assertThat(policy.permitsAt(1L, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, changedAt))
                .isEmpty();
    }

    @Test
    void shouldShowAuthorizedMigratedFeedbackWithoutACertifiedPracticeVersion() {
        var archived = resultBuilder(result())
                .evidenceVersion((short) 0)
                .practiceVersionId(null)
                .build();
        when(authorization.permitsAll(1L, facts(List.of(archived)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .thenReturn(Set.of(archived.getId()));
        assertThat(policy.permitsShown(1L, facts(List.of(archived)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .containsExactly(archived.getId());
        assertThat(policy.permitsAll(1L, facts(List.of(archived)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isEmpty();
    }

    /**
     * A freshness read that knows the currentness of each result's sources. A result's sources are current unless the
     * test says they are stale.
     */
    private static final class KnownFreshness implements FreshnessRead {
        private final Set<UUID> stale = new HashSet<>();

        void stale(Result result) {
            stale.add(result.getId());
        }

        @Override
        public Map<UUID, Currentness> currentness(long workspaceId, Collection<ResultFreshness.Claim> claims) {
            return claims.stream()
                    .collect(Collectors.toMap(
                            ResultFreshness.Claim::id,
                            claim -> stale.contains(claim.id()) ? Currentness.STALE : Currentness.CURRENT));
        }
    }
}
