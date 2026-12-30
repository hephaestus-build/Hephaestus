package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewWriters;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessDecision;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemTransactions;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSourceFingerprints;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkCapture;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ResultFreshnessTest {
    private static final SourceKind LINKED = new SourceKind("scm.linked-work-items");
    private static final String FINGERPRINT = "a".repeat(64);
    private static final Instant CAPTURED_AT = Instant.parse("2026-11-03T14:05:00Z");

    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final ResultFreshness freshness = new ResultFreshness(practices, items, results);
    private final ItemRef item = new ItemRef(1, 7, new ItemKind("scm.pull_request"), 70L, null);

    @Test
    void shouldReadEachSubmittedVersionWhenResultsOfTheSameBoardShareARead() {
        var board = new ItemRef(1, 7, new ItemKind("design.board"), 70L, null);
        var elements = new SourceKind("design.work.elements");
        var first = result();
        var second = result();
        var firstVersion = new ItemVersion(UUID.randomUUID().toString(), null);
        var secondVersion = new ItemVersion(UUID.randomUUID().toString(), null);
        String secondFingerprint = "b".repeat(64);
        when(practices.sourceCaptures(eq(1L), any(), any()))
                .thenReturn(List.of(
                        new ResultSourceCapture(
                                first.getReviewId(),
                                first.getPracticeId(),
                                first.getItemId(),
                                ReviewKind.ITEM,
                                ReviewOrigin.REQUEST,
                                null,
                                firstVersion.value(),
                                decision(CAPTURED_AT, Map.of(elements.value(), FINGERPRINT)),
                                null),
                        new ResultSourceCapture(
                                second.getReviewId(),
                                second.getPracticeId(),
                                second.getItemId(),
                                ReviewKind.ITEM,
                                ReviewOrigin.REQUEST,
                                null,
                                secondVersion.value(),
                                decision(CAPTURED_AT, Map.of(elements.value(), secondFingerprint)),
                                null)));
        when(items.read(board, Set.of(elements), null, firstVersion))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(elements, FINGERPRINT), null));
        when(items.read(board, Set.of(elements), null, secondVersion))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(elements, secondFingerprint), null));

        var states =
                freshness.asOneRead(1, () -> freshness.freshness(1, facts(List.of(first, second)), Map.of(7L, board)));

        assertThat(states)
                .containsEntry(first.getId(), Freshness.current(CAPTURED_AT))
                .containsEntry(second.getId(), Freshness.current(CAPTURED_AT));
    }

    /** An unverifiable check always names why: the capture code of the read that failed, or what was missing. */
    @Test
    void shouldNameWhyAPracticeStartCannotVerifyItsSources() {
        var core = new SourceKind("scm.pull-request.core");
        var facts = JsonMapper.builder().build().createObjectNode();
        facts.putObject("sourceFingerprints").put(core.value(), FINGERPRINT).put(LINKED.value(), FINGERPRINT);
        when(items.find(1, 7)).thenReturn(Optional.of(item));
        when(items.read(eq(item), eq(Set.of(core, LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(), "OCCASION_EVIDENCE_UNAVAILABLE"));

        var failed = freshness.check(1, 7, null, null, facts);
        assertThat(failed.currentness()).isEqualTo(Currentness.UNVERIFIABLE);
        assertThat(failed.unread()).containsExactlyInAnyOrder(core.value(), LINKED.value());
        assertThat(failed.unreadReason()).isEqualTo("OCCASION_EVIDENCE_UNAVAILABLE");

        when(items.read(eq(item), eq(Set.of(core, LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(core, FINGERPRINT), null));
        assertThat(freshness.check(1, 7, null, null, facts).unreadReason())
                .as("one source read nothing while the read ran")
                .isEqualTo("SOURCE_UNREAD");

        assertThat(freshness
                        .check(1, 7, null, null, JsonMapper.builder().build().createObjectNode())
                        .unreadReason())
                .isEqualTo("RECORD_MISSING");

        when(items.read(eq(item), eq(Set.of(core, LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(core, FINGERPRINT, LINKED, FINGERPRINT), null));
        assertThat(freshness.check(1, 7, null, null, facts).unreadReason()).isNull();
    }

    @Test
    void shouldBeUnverifiableWithItsCaptureTimeWhenTheCurrentWorkCannotBeReadUntilItCanBeReadAgain() {
        var result = result();
        captured(result, decision(CAPTURED_AT, Map.of(LINKED.value(), FINGERPRINT)));
        when(items.findAll(eq(1L), any())).thenReturn(Map.of(7L, item));
        when(items.read(eq(item), eq(Set.of(LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(), null));

        assertThat(freshness.freshness(1, facts(List.of(result)), Map.of(7L, item)))
                .containsEntry(
                        result.getId(),
                        new Freshness(
                                new ResultValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), CAPTURED_AT));
        assertThat(freshness.states(1, List.of(result))).containsEntry(result.getId(), Currentness.UNVERIFIABLE);

        when(items.read(eq(item), eq(Set.of(LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(LINKED, FINGERPRINT), null));

        assertThat(freshness.freshness(1, facts(List.of(result)), Map.of(7L, item)))
                .containsEntry(result.getId(), Freshness.current(CAPTURED_AT));
    }

    @Test
    void shouldBeUnverifiableWithoutATimeWhenTheCaptureRecordIsMissing() {
        var result = result();
        when(practices.sourceCaptures(eq(1L), any(), any())).thenReturn(List.of());

        assertThat(freshness.freshness(1, facts(List.of(result)), Map.of(7L, item)))
                .containsEntry(result.getId(), Freshness.recordMissing());
    }

    @Test
    void shouldKeepTheDiffResultCurrentWhenAnotherPracticeNeedsAnExpiredOccasionRecord() {
        var source = mock(ScmItemService.class);
        var reader = new ScmSourceFingerprints(source, mock(ScmWorkCapture.class), mock(ScmItemTransactions.class));
        var query = new ProductItemQuery(
                mock(WorkItems.class),
                List.of(source),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new JsonMapper(),
                List.of(reader),
                mock(ReviewWriters.class));
        var occasion = UUID.randomUUID();
        var base = "a".repeat(40);
        var head = "b".repeat(40);
        var version = ScmVersion.pullRequest(base, head, "Pull request", null);
        var snapshot = mock(ItemSnapshot.class);
        when(snapshot.version()).thenReturn(version);
        when(source.supports(item)).thenReturn(true);
        when(source.pin(item, null)).thenReturn(snapshot);
        when(source.pinOccasion(item, version, occasion))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE, "EXPIRED"));

        var diff = new SourceKind("scm.pull-request.diff");
        var diffResult = result();
        var recordResult = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(diffResult.getWorkspaceId())
                .reviewId(diffResult.getReviewId())
                .practiceId(4)
                .itemId(diffResult.getItemId())
                .outcome(ResultOutcome.MET)
                .recordedAt(diffResult.getRecordedAt())
                .build();
        when(practices.sourceCaptures(eq(1L), any(), any()))
                .thenReturn(List.of(
                        new ResultSourceCapture(
                                diffResult.getReviewId(),
                                diffResult.getPracticeId(),
                                diffResult.getItemId(),
                                ReviewKind.ITEM,
                                ReviewOrigin.EVENT,
                                occasion,
                                null,
                                decision(
                                        CAPTURED_AT,
                                        Map.of(diff.value(), SourceFingerprint.git(diff, base + ":" + head))),
                                null),
                        new ResultSourceCapture(
                                recordResult.getReviewId(),
                                recordResult.getPracticeId(),
                                recordResult.getItemId(),
                                ReviewKind.ITEM,
                                ReviewOrigin.EVENT,
                                occasion,
                                null,
                                decision(CAPTURED_AT, Map.of(LINKED.value(), FINGERPRINT)),
                                null)));

        assertThat(new ResultFreshness(practices, query, results)
                        .freshness(1, facts(List.of(diffResult, recordResult)), Map.of(7L, item)))
                .containsEntry(
                        recordResult.getId(),
                        new Freshness(new ResultValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), CAPTURED_AT))
                .containsEntry(diffResult.getId(), Freshness.current(CAPTURED_AT));
    }

    @Test
    void shouldDistinguishAReplacementFromMissingWork() {
        var replaced = result();
        var missing = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(3)
                .itemId(8)
                .outcome(ResultOutcome.MET)
                .recordedAt(CAPTURED_AT.plusSeconds(600))
                .build();
        when(results.findReplacedIds(eq(1L), any())).thenReturn(List.of(replaced.getId(), missing.getId()));

        var states = freshness.freshness(1, facts(List.of(replaced, missing)), Map.of(7L, item));

        assertThat(states.get(replaced.getId()))
                .extracting(Freshness::validity)
                .isEqualTo(new ResultValidity.Old(NoLongerHolds.NEWER_RESULT, false));
        assertThat(states.get(missing.getId()))
                .as("work that is gone comes before a newer result")
                .extracting(Freshness::validity)
                .isEqualTo(new ResultValidity.Old(NoLongerHolds.WORK_GONE, false));
        verifyNoInteractions(items);
    }

    @Test
    void shouldKeepTheCaptureTimeOfAResultWhoseWorkChanged() {
        var result = result();
        captured(result, decision(CAPTURED_AT, Map.of(LINKED.value(), FINGERPRINT)));
        when(items.read(eq(item), eq(Set.of(LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(LINKED, "b".repeat(64)), null));

        assertThat(freshness.freshness(1, facts(List.of(result)), Map.of(7L, item)))
                .containsEntry(result.getId(), Freshness.compared(Currentness.STALE, CAPTURED_AT));
    }

    @Test
    void shouldReadTheCaptureTimeFromTheReadinessDecisionThatACaptureRecords() {
        var result = result();
        ObjectNode facts = new JsonMapper()
                .valueToTree(new AutomatedReviewReadinessDecision(
                        "issue-traceability-and-lifecycle",
                        CAPTURED_AT,
                        false,
                        List.of(AutomatedReviewReadinessReason.NO_AUTOMATED_REVIEW),
                        List.of()));
        facts.putObject("sourceFingerprints").put(LINKED.value(), FINGERPRINT);
        captured(result, facts);
        when(items.read(eq(item), eq(Set.of(LINKED)), any(), isNull()))
                .thenReturn(new ProductItemQuery.FingerprintRead(Map.of(), null));

        assertThat(freshness
                        .freshness(1, facts(List.of(result)), Map.of(7L, item))
                        .get(result.getId()))
                .isEqualTo(new Freshness(
                        new ResultValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), CAPTURED_AT));
    }

    @Test
    void shouldRefuseToSyncInsideATransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> freshness.sync(1, List.of(result())))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("outside a database transaction");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(items);
    }

    /**
     * One read keeps what a read of a piece of work answered. A later check of fewer kinds takes that answer; a check
     * that names another kind reads all of them again, as one read. Outside one read every check reads.
     */
    @Test
    void shouldReuseAReadThatAnsweredEveryKindInOneRead() {
        var core = new SourceKind("scm.pull-request.core");
        var checks = new SourceKind("scm.pull-request.checks");
        var coreOnly = result();
        var both = result();
        capturedAll(Map.of(
                coreOnly, decision(CAPTURED_AT, Map.of(core.value(), FINGERPRINT)),
                both, decision(CAPTURED_AT, Map.of(core.value(), FINGERPRINT, checks.value(), FINGERPRINT))));
        when(items.read(eq(item), any(), any(), isNull())).thenAnswer(call -> {
            Set<SourceKind> kinds = call.getArgument(1);
            return new ProductItemQuery.FingerprintRead(
                    kinds.stream().collect(Collectors.toMap(Function.identity(), kind -> FINGERPRINT)), null);
        });
        var refs = Map.of(7L, item);

        var states = freshness.asOneRead(
                1,
                () -> List.of(
                        freshness.freshness(1, facts(List.of(coreOnly)), refs).get(coreOnly.getId()),
                        freshness.freshness(1, facts(List.of(both)), refs).get(both.getId()),
                        freshness.freshness(1, facts(List.of(both)), refs).get(both.getId())));

        assertThat(states).extracting(Freshness::currentness).containsOnly(Currentness.CURRENT);
        verify(items).read(item, Set.of(core), null, null);
        verify(items).read(item, Set.of(core, checks), null, null);
        verify(items, times(2)).read(eq(item), any(), any(), isNull());
        freshness.freshness(1, facts(List.of(coreOnly)), refs);
        verify(items, times(3)).read(eq(item), any(), any(), isNull());
    }

    /**
     * A read that fails keeps no answer, so a later check reads again. A result whose kinds are the shared read's own
     * takes its failure without a second read of the same kinds, and a check of fewer kinds reads its own.
     */
    @Test
    void shouldKeepNoAnswerOfAReadThatFailedInOneRead() {
        var core = new SourceKind("scm.pull-request.core");
        var both = result();
        var coreOnly = result();
        capturedAll(Map.of(
                both, decision(CAPTURED_AT, Map.of(core.value(), FINGERPRINT, LINKED.value(), FINGERPRINT)),
                coreOnly, decision(CAPTURED_AT, Map.of(core.value(), FINGERPRINT))));
        when(items.read(eq(item), any(), any(), isNull())).thenAnswer(call -> {
            Set<SourceKind> kinds = call.getArgument(1);
            return kinds.contains(LINKED)
                    ? new ProductItemQuery.FingerprintRead(Map.of(), "OCCASION_EVIDENCE_UNAVAILABLE")
                    : new ProductItemQuery.FingerprintRead(Map.of(core, FINGERPRINT), null);
        });
        var refs = Map.of(7L, item);

        var states = freshness.asOneRead(
                1,
                () -> List.of(
                        freshness.freshness(1, facts(List.of(both)), refs).get(both.getId()),
                        freshness.freshness(1, facts(List.of(both)), refs).get(both.getId()),
                        freshness.freshness(1, facts(List.of(coreOnly)), refs).get(coreOnly.getId())));

        assertThat(states)
                .extracting(Freshness::currentness)
                .containsExactly(Currentness.UNVERIFIABLE, Currentness.UNVERIFIABLE, Currentness.CURRENT);
        verify(items, times(2)).read(item, Set.of(core, LINKED), null, null);
        verify(items).read(item, Set.of(core), null, null);
        verify(items, times(3)).read(eq(item), any(), any(), isNull());
    }

    @Test
    void shouldKeepFeedbackStaleWhenNeitherMirrorRevisionMatchesItsCapture() {
        var comments = new SourceKind("scm.general-review-comments");
        var threads = new SourceKind("scm.review-threads");
        var changed = "b".repeat(64);
        var commentsOnly = result();
        var both = result();
        capturedAll(Map.of(
                commentsOnly, decision(CAPTURED_AT, Map.of(comments.value(), FINGERPRINT)),
                both, decision(CAPTURED_AT, Map.of(comments.value(), FINGERPRINT, threads.value(), FINGERPRINT))));
        var before = Map.of(comments, FINGERPRINT, threads, changed);
        var after = Map.of(comments, changed, threads, FINGERPRINT);
        var mirror = new AtomicReference<>(before);
        when(items.read(eq(item), any(), any(), isNull())).thenAnswer(call -> {
            Set<SourceKind> kinds = call.getArgument(1);
            var observed = mirror.get();
            return new ProductItemQuery.FingerprintRead(
                    kinds.stream().collect(Collectors.toMap(Function.identity(), observed::get)), null);
        });
        var refs = Map.of(7L, item);
        assertThat(freshness.freshness(1, facts(List.of(both)), refs))
                .containsEntry(both.getId(), Freshness.compared(Currentness.STALE, CAPTURED_AT));

        var actual = freshness.asOneRead(1, () -> {
            assertThat(freshness.freshness(1, facts(List.of(commentsOnly)), refs))
                    .containsEntry(commentsOnly.getId(), Freshness.current(CAPTURED_AT));
            mirror.set(after);
            return freshness.freshness(1, facts(List.of(both)), refs);
        });

        assertThat(freshness.freshness(1, facts(List.of(both)), refs))
                .containsEntry(both.getId(), Freshness.compared(Currentness.STALE, CAPTURED_AT));
        assertThat(actual).containsEntry(both.getId(), Freshness.compared(Currentness.STALE, CAPTURED_AT));
    }

    private void capturedAll(Map<Result, ObjectNode> decisions) {
        when(practices.sourceCaptures(eq(1L), any(), any()))
                .thenReturn(decisions.entrySet().stream()
                        .map(entry -> new ResultSourceCapture(
                                entry.getKey().getReviewId(),
                                entry.getKey().getPracticeId(),
                                entry.getKey().getItemId(),
                                ReviewKind.ITEM,
                                ReviewOrigin.REQUEST,
                                null,
                                null,
                                entry.getValue(),
                                null))
                        .toList());
    }

    private Result result() {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(3)
                .itemId(7)
                .outcome(ResultOutcome.MET)
                .recordedAt(CAPTURED_AT.plusSeconds(600))
                .build();
    }

    private void captured(Result result, ObjectNode decision) {
        when(practices.sourceCaptures(eq(1L), any(), any()))
                .thenReturn(List.of(new ResultSourceCapture(
                        result.getReviewId(),
                        result.getPracticeId(),
                        result.getItemId(),
                        ReviewKind.ITEM,
                        ReviewOrigin.REQUEST,
                        null,
                        null,
                        decision,
                        null)));
    }

    private static ObjectNode decision(Instant decidedAt, Map<String, String> fingerprints) {
        var decision = new JsonMapper().createObjectNode();
        decision.put("decidedAt", decidedAt.toString());
        var sources = decision.putObject("sourceFingerprints");
        fingerprints.forEach(sources::put);
        return decision;
    }
}
