package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmission;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewClosure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.QuoteWriters;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class RunOutcomesTest {
    private final JsonMapper json = JsonMapper.builder().build();
    /** The published version of the workflow that the run executes. */
    private final ObjectNode version = json.createObjectNode().put("id", "3").put("workflow", "default");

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
            new ReviewRun(7, review.getId(), version, json.createArrayNode(), null, Instant.EPOCH);
    private final ReviewTarget target = new ReviewTarget(run, 5, 6, 9, 13L, "AUTHOR");
    private final ResultAdmission admission = mock(ResultAdmission.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ReviewItem reviewItem = ReviewItem.builder().build();
    private final ReviewClosure closure = mock(ReviewClosure.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final FeedbackModeQuery modes = mock(FeedbackModeQuery.class);
    private final RuntimeControls controls = mock(RuntimeControls.class);
    private final RuntimePayments payments = mock(RuntimePayments.class);
    private final RunSections sections = new RunSections(List.of());
    private final RunOutcomes outcomes = new RunOutcomes(
            mock(OwnerScope.class),
            runs,
            targets,
            reviews,
            items,
            closure,
            events,
            Clock.systemUTC(),
            controls,
            payments,
            new RunAdmission(reviews, practices, items, modes, admission, json, events, Clock.systemUTC()),
            sections);
    private final AccountIdentityQuery accounts = mock(AccountIdentityQuery.class);
    private final RunJudgment evidence = new RunJudgment(
            Map.of(
                    "a",
                    new PinnedSources.Entry(
                            "a",
                            "r1",
                            "text",
                            "exact",
                            null,
                            null,
                            null,
                            List.of(),
                            new SourceKind("scm.issue.core"),
                            null,
                            List.of())),
            accounts,
            sections);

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
        when(items.lockAssignment(7, review.getId(), 5, 9)).thenReturn(Optional.of(reviewItem));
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
    void shouldKeepTheSearchOnTheProblemThatHasNoQuote() {
        var assignment = selected().assignment(target);
        var source = new SourceKind("scm.pull-request.description");
        when(assignment.practice().reads()).thenReturn(List.of(new PinnedPractice.Read(source, ReadNeed.REQUIRED)));
        var judgment = json.readTree("""
            {"outcome":"NOT_MET","summary":"Two problems","problems":[
             {"kind":"missing","statement":"No reference","severity":"MINOR","scope":"record",
              "expected":"issue reference","search":{"query":{"mode":"issueReference"}},"quotes":[]},
             {"kind":"observed","statement":"An unrelated issue","severity":"MAJOR",
              "quotes":[{"source":"a","revision":"r1","from":1,"to":1,"quote":"exact"}]}]}
            """);
        var result = evidence.candidate(target, assignment, judgment);
        var missing = result.problems().getFirst();
        assertThat(missing.citations()).isEmpty();
        var basis = json.valueToTree(missing.basis());
        assertThat(basis.path("type").asString()).isEqualTo("state");
        assertThat(basis.at("/search/consulted/0").asString()).isEqualTo(source.value());
        assertThat(basis.at("/search/lookedFor").asString()).isEqualTo("issue reference");
        assertThat(basis.at("/search/boundary").asString()).isEqualTo("Pull request title, description and branch");
        assertThat(json.valueToTree(result.problems().getLast().basis()).has("search"))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNSUPPORTED", "WITHHELD", "UNAVAILABLE", "INCOMPLETE"})
    void shouldKeepTheFirstReadFailureWhenNoResultWasPossible(String reason) {
        var body = answer();
        body.remove("judgment");
        body.put("kind", "partial");
        body.putArray("missing").addObject().put("reason", reason);
        var locked = selected();
        outcomes.close(locked, body, evidence);
        outcomes.close(locked, body, evidence);
        assertThat(target.getReason()).isEqualTo(reason);
        assertThat(reviewItem.getAttemptedAt())
                .as("the practice ended without a result")
                .isNotNull();
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @ParameterizedTest
    @CsvSource({
        "default,                             record:complete,                      false",
        "default,                             record:complete commits:unavailable,  false",
        "default,                             record:complete commits:complete,     true",
        "commit-subjects-explain-each-change, record:complete,                      true",
        "commit-subjects-explain-each-change, record:complete commits:unavailable,  false",
        "commit-subjects-explain-each-change, record:complete commits:partial,      false",
        "commit-subjects-explain-each-change, record:complete commits:complete,     true",
    })
    void shouldAcceptNoResultBehindAReadThatFailed(String workflow, String reads, boolean accepted) {
        var core = new SourceKind("scm.pull-request.core");
        var split = new RunSections(List.of(new SourceSections() {
            @Override
            public Map<SourceKind, String> sections() {
                return Map.of();
            }

            @Override
            public Map<SourceKind, String> rest() {
                return Map.of(core, "commits");
            }
        }));
        var practice = mock(PinnedPractice.class);
        when(practice.reads()).thenReturn(List.of(new PinnedPractice.Read(core, ReadNeed.COMPLETE)));
        var assignment = mock(ReviewAssignmentSnapshot.class);
        when(assignment.practice()).thenReturn(practice);
        var body = json.createObjectNode();
        var receipts = body.putArray("coverage").addObject().putArray("receipts");
        for (var read : reads.split(" "))
            receipts.addObject().put("scope", read.split(":")[0]).put("status", read.split(":")[1]);

        assertThat(new RunJudgment(Map.of(), accounts, split).covered(assignment, body, !workflow.equals("default")))
                .isEqualTo(accepted);
    }

    @Test
    void shouldKeepAnOfficialResultAndNotifyItsPersonOnceAcrossReplays() {
        var result = Result.builder().id(UUID.randomUUID()).build();
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new ResultAdmission.Admitted(result, null, List.of()));
        var locked = selected();
        var body = answer();
        var first = outcomes.close(locked, body, evidence);
        assertThat(first.path("closure").has("readers")).isFalse();
        assertThat(first.path("closure").path("id").asString())
                .isEqualTo(result.getId().toString());
        assertThat(outcomes.close(locked, body, evidence)).isEqualTo(first);
        body.put("kind", "unchecked");
        assertThatThrownBy(() -> outcomes.close(locked, body, evidence)).isInstanceOf(IllegalArgumentException.class);
        verify(admission)
                .admit(
                        eq(7L),
                        eq(review),
                        argThat(closed -> target.getId().equals(closed.targetId())
                                && "default".equals(closed.workflowKey())
                                // The person of the target, and not the person who asked for the review.
                                && About.account(13, "AUTHOR")
                                        .equals(closed.candidate().about())),
                        any());
        verify(events).publishEvent(new ResultAccepted(7, review.getId(), result.getId(), 13));
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(admission, events);
    }

    @Test
    void shouldKeepTheFeedbackModeOfTheFirstResult() {
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new ResultAdmission.Admitted(
                        Result.builder().id(UUID.randomUUID()).build(), null, List.of()));
        var locked = selected();
        var practice = ReviewPractice.builder().practiceId(5).build();
        when(practices.lockAssignments(7, review.getId())).thenReturn(List.of(practice));
        when(modes.effectiveModes(7, List.of(5L))).thenReturn(Map.of(5L, FeedbackMode.ON_REQUEST));

        outcomes.close(locked, answer(), evidence);

        assertThat(practice.getSealedFeedbackMode()).isEqualTo(FeedbackMode.ON_REQUEST);
    }

    @Test
    void shouldEndAPracticeOnlyWithItsLastPerson() {
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new ResultAdmission.Admitted(
                        Result.builder().id(UUID.randomUUID()).build(), null, List.of()));
        var selected = selected();
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var otherPractice = new ReviewTarget(run, 8, 10, 9, 15L, "AUTHOR");
        var locked = new RunAuthority.Locked(
                review, run, List.of(target, other, otherPractice), selected.assignments(), Set.of());

        outcomes.close(locked, answer(), evidence);
        assertThat(reviewItem.getState()).isEqualTo(ReviewItemState.JUDGED);
        assertThat(reviewItem.getAttemptedAt()).isNull();

        var unchecked = json.createObjectNode()
                .put("kind", "unchecked")
                .put("target", other.getId().toString())
                .put("reason", "UNAVAILABLE");
        outcomes.close(locked, unchecked, evidence);
        assertThat(reviewItem.getAttemptedAt()).isNotNull();
    }

    @Test
    void shouldKeepATrialInItsReportWithoutPublishingOrWritingAResult() {
        review.setKind(ReviewKind.TRIAL);
        review.setOrigin(ReviewOrigin.TRIAL);
        var reply = outcomes.close(selected(), answer(), evidence);
        assertThat(reply.path("kind").asString()).isEqualTo("trial");
        assertThat(review.getReport()).isNotNull();
        assertThat(target.getResultId()).isNull();
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void shouldPinTheBoardWriterWithTheFirstAcceptedResult() {
        when(reviews.pinBoardFeedback(7, review.getId())).thenReturn(1);
        review.setAudience(ReviewAudience.BOARD);
        var result = Result.builder().id(UUID.randomUUID()).build();
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new ResultAdmission.Admitted(result, null, List.of()));
        var locked = selected();
        outcomes.close(locked, answer(), evidence);
        outcomes.close(locked, answer(), evidence);
        verify(reviews).pinBoardFeedback(7, review.getId());
        verify(events).publishEvent(new ResultAccepted(7, review.getId(), result.getId(), 51));
    }

    @Test
    void shouldAddressTheVerifiedBoardRequesterOnly() {
        review.setAudience(ReviewAudience.BOARD);
        assertThat(ResultNotificationAccess.recipient(review, null)).isEqualTo(51L);
        review.setRequestedById(null);
        assertThat(ResultNotificationAccess.recipient(review, 13L)).isNull();
    }

    @Test
    void shouldStoreTheExactSourceWhenTheModelReindentsAQuote() {
        var proof = new RunJudgment(
                Map.of(
                        "a",
                        new PinnedSources.Entry(
                                "a",
                                "r1",
                                "text",
                                "one\n    two",
                                null,
                                null,
                                null,
                                List.of(),
                                new SourceKind("scm.issue.core"),
                                null,
                                List.of())),
                accounts,
                sections);
        var judgment = answer().required("judgment");
        ((ObjectNode) judgment.at("/evidence/0/quotes/0")).put("to", 2).put("quote", "one\ntwo");
        var result = proof.candidate(target, selected().assignment(target), judgment);
        assertThat(result.evidence().citations().getFirst().quote()).isEqualTo("one\n    two");
    }

    /** A read of the change gives a file's patch, and the reader sees the lines of the file. */
    @ParameterizedTest
    @CsvSource({
        "NEW, 6, 6, 10, 10",
        "NEW, 8, 9, 11, 12",
        "NEW, 7, 8, 11, 11",
        "NEW, 7, 7, 0, 0",
        "NEW, 1, 5, 0, 0",
        "NEW, 12, 12, 41, 41",
        "OLD, 7, 7, 11, 11",
        "OLD, 8, 8, 0, 0"
    })
    void shouldNameTheLinesOfTheFileWhenAQuoteIsReadFromItsPatch(
            CitationSide side, int from, int to, int first, int last) {
        var patch = """
                diff --git a/src/Main.java b/src/Main.java
                index 1111111..2222222 100644
                --- a/src/Main.java
                +++ b/src/Main.java
                @@ -10,3 +10,3 @@ class Main {
                 int kept;
                --- counter;
                +++ counter;
                 int after;
                @@ -40,2 +40,3 @@
                 int far;
                +int added;
                 int end;
                """;
        assertThat(quoted("src/Main.java", patch, side, from, to))
                .extracting(EvidenceCitation::startLine, EvidenceCitation::endLine)
                .containsExactly(first, last);
        assertThat(quoted("fixtures/main.patch", patch, side, from, to))
                .as("a file of the repository that holds a patch")
                .extracting(EvidenceCitation::startLine, EvidenceCitation::endLine)
                .containsExactly(from, to);
    }

    @Test
    void shouldNameNoLineWhenTheQuotedFileIsDeleted() {
        var patch = """
                diff --git a/src/Main.java b/src/Main.java
                deleted file mode 100644
                index 1111111..0000000
                --- a/src/Main.java
                +++ /dev/null
                @@ -1 +0,0 @@
                -int gone;
                """;
        assertThat(quoted("src/Main.java", patch, CitationSide.NEW, 7, 7))
                .extracting(EvidenceCitation::startLine, EvidenceCitation::endLine)
                .containsExactly(0, 0);
    }

    private EvidenceCitation quoted(String path, String text, CitationSide side, int from, int to) {
        var kind = new SourceKind("scm.pull-request.diff");
        var entry = new PinnedSources.Entry("a", "r1", path, text, null, null, null, List.of(), kind, side, List.of());
        var judgment = answer().required("judgment");
        ((ObjectNode) judgment.at("/evidence/0/quotes/0"))
                .put("from", from)
                .put("to", to)
                .put("quote", String.join("\n", text.lines().toList().subList(from - 1, to)));
        return new RunJudgment(Map.of("a", entry), accounts, sections)
                .candidate(target, selected().assignment(target), judgment)
                .evidence()
                .citations()
                .getFirst();
    }

    /** An erasure finds the quote by either: a writer can have no account, and can unlink one later. */
    @Test
    void shouldNameEachWriterOfAQuoteByKeyAndTheAccountOfOneWhoHasIt() {
        var linked = new PersonIdentity(3, "ada", null);
        var unlinked = new PersonIdentity(4, "U1", "T1");
        when(accounts.resolveHolderAccountId(3L, "ada", "")).thenReturn(Optional.of(77L));
        when(accounts.resolveHolderAccountId(4L, "U1", "T1")).thenReturn(Optional.empty());
        var proof = new RunJudgment(
                Map.of(
                        "a",
                        new PinnedSources.Entry(
                                "a",
                                "r1",
                                "text",
                                "exact",
                                "Ada",
                                null,
                                null,
                                List.of(),
                                new SourceKind("scm.issue.core"),
                                null,
                                List.of(linked, unlinked))),
                accounts,
                sections);
        var result = proof.candidate(target, selected().assignment(target), answer().required("judgment"));
        assertThat(result.evidence().citations())
                .singleElement()
                .extracting(EvidenceCitation::writers)
                .isEqualTo(new QuoteWriters(
                        List.of(SourceDependencies.writer(linked), SourceDependencies.writer(unlinked)), List.of(77L)));
    }

    @Test
    void shouldCloseAnUnreportedTargetOnceAndLeaveAnAcceptedSiblingIntact() {
        var selected = selected();
        var result = UUID.randomUUID();
        target.close("first", answer(), result, null, Instant.EPOCH);
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var both = List.of(target, other);
        var locked = new RunAuthority.Locked(review, run, both, selected.assignments(), Set.of());
        var entityManager = mock(EntityManager.class);
        ReflectionTestUtils.setField(outcomes, "entityManager", entityManager);
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(both);
        var end = json.createObjectNode()
                .put("kind", "end")
                .put("run", run.getRunId().toString())
                .put("position", 1)
                .put("state", "finished");
        var reply = outcomes.record(locked, end);
        when(runs.digest(7, run.getRunId(), 1)).thenReturn(Optional.of(RuntimeProtocol.digest(end)));
        assertThat(outcomes.record(locked, end)).isEqualTo(reply);
        verify(payments).stopWaiting(7, run.getRunId());
        assertThat(other.getReason()).isEqualTo("NO_RESULT");
        assertThat(target.getResultId()).isEqualTo(result);
        verify(entityManager).persist(any(RunEvent.class));
        verify(closure).finish(eq(review), eq(ReviewStatus.PARTIAL), eq(ReviewStopReason.EXECUTION_INCOMPLETE), any());
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void shouldPreserveTheSearchBoundaryAndMaskCredentialsInReaderText() {
        var judgment = (ObjectNode) answer().required("judgment");
        var marker = "alice:example";
        judgment.put("summary", "Look at https://" + marker + "@example.org");
        ((ObjectNode) judgment.at("/evidence/0"))
                .put("kind", "missing")
                .put("scope", "discussion")
                .put("expected", "reviewed");
        var candidate = evidence.candidate(target, selected().assignment(target), judgment);
        assertThat(candidate.summary()).doesNotContain(marker);
        var warrant = candidate.evidence().search();
        assertThat(warrant).isNotNull();
        assertThat(warrant.lookedFor()).isEqualTo("reviewed");
        assertThat(warrant.boundary()).isEqualTo("discussion");
    }

    @Test
    void shouldRecoverAfterLosingTheStartReplyAndThenTheEndEventWithoutLosingAResult() {
        var selected = selected();
        var result = UUID.randomUUID();
        target.close("first", answer(), result, null, Instant.EPOCH);
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var both = List.of(target, other);
        var locked = new RunAuthority.Locked(review, run, both, selected.assignments(), Set.of());
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(both);
        assertThat(outcomes.reconcile(locked, "absent")).isFalse();
        assertThat(run.getStartAckAt()).isNull();
        assertThat(outcomes.reconcile(locked, "waiting")).isTrue();
        assertThat(run.getStartAckAt()).isNotNull();
        assertThat(run.getEndedAt()).isNull();
        assertThatThrownBy(() -> outcomes.reconcile(locked, "unknown")).isInstanceOf(IllegalArgumentException.class);
        assertThat(other.getClosedAt()).isNull();
        assertThat(outcomes.reconcile(locked, "failed")).isTrue();
        assertThat(outcomes.reconcile(locked, "failed")).isTrue();
        verify(payments).stopWaiting(7, run.getRunId());
        assertThat(run.getEndedAt()).isNotNull();
        assertThat(other.getReason()).isEqualTo("WORKFLOW_FAILED");
        assertThat(target.getResultId()).isEqualTo(result);
        verify(closure).finish(eq(review), eq(ReviewStatus.PARTIAL), eq(ReviewStopReason.EXECUTION_INCOMPLETE), any());
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAllRunsOnReplacementOrCancellationAndKeepAnAcceptedResult(boolean replaced) {
        var sibling =
                new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var other = new ReviewTarget(sibling, 8, 10, 9, 15L, "AUTHOR");
        var open = ReviewItem.builder().practiceId(8).itemId(9).build();
        when(items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(7, review.getId()))
                .thenReturn(List.of(open));
        var result = UUID.randomUUID();
        if (!replaced) target.close("first", answer(), result, null, Instant.EPOCH);
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run, sibling));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target, other));

        var reason = replaced ? ReviewStopReason.REPLACED : ReviewStopReason.CANCELLED;
        outcomes.canceled(new ReviewCancellationRequested(review.getId(), 7, reason));
        verify(payments).stopWaiting(7, run.getRunId());
        verify(payments).stopWaiting(7, sibling.getRunId());

        assertThat(run.getEndedAt()).isNotNull();
        assertThat(sibling.getEndedAt()).isNotNull();
        assertThat(open.getAttemptedAt()).isNotNull();
        assertThat(other.getReason()).isEqualTo(replaced ? "SUPERSEDED" : "STOPPED");
        if (replaced) assertThat(target.getReason()).isEqualTo("SUPERSEDED");
        else {
            assertThat(target.getResultId()).isEqualTo(result);
            assertThat(target.getReason()).isNull();
        }
        verifyNoInteractions(admission, closure);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verify(events).publishEvent(new RunUpdates.Change(7, sibling.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void shouldReportAnUnassignedItemEvenWhenEverySelectedTargetFinished() {
        var item = ReviewItem.builder().practiceId(5).itemId(10).build();
        target.close("checked", json.createObjectNode().put("kind", "checked"), null, null, Instant.EPOCH);
        seal(List.of(target), List.of(item));
        assertThat(item.getReason()).isEqualTo("NO_RESULT");
        verify(closure).finish(eq(review), eq(ReviewStatus.PARTIAL), eq(ReviewStopReason.EXECUTION_INCOMPLETE), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEachItemsOwnReasonRegardlessOfTargetOrder(boolean reverse) {
        var first = ReviewItem.builder().practiceId(5).itemId(9).build();
        var second = ReviewItem.builder().practiceId(5).itemId(10).build();
        var other = new ReviewTarget(run, 5, 6, 10, 15L, "AUTHOR");
        var peer = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        target.close("invalid", json.createObjectNode(), null, "INVALID_ANSWER", Instant.EPOCH);
        peer.close("failure", json.createObjectNode(), null, "WORKFLOW_FAILED", Instant.EPOCH);
        other.close("missing", json.createObjectNode(), null, "UNAVAILABLE", Instant.EPOCH);
        var selected = List.of(target, peer, other);
        seal(reverse ? selected.reversed() : selected, List.of(first, second));
        assertThat(first.getReason()).isEqualTo("INCOMPLETE");
        assertThat(second.getReason()).isEqualTo("UNAVAILABLE");
        assertThat(target.getReason()).isEqualTo("INVALID_ANSWER");
        assertThat(peer.getReason()).isEqualTo("WORKFLOW_FAILED");
        verify(closure).finish(eq(review), eq(ReviewStatus.PARTIAL), eq(ReviewStopReason.EXECUTION_INCOMPLETE), any());
    }

    private void pinForNotification() {
        var manifest = UUID.randomUUID();
        var pin = RuntimeProtocol.object();
        pin.putObject("manifest").put("id", manifest.toString());
        review.setRuntimePin(pin);
        review.setRuntimeManifestId(manifest);
        review.setItemVersion("head");
    }

    @Test
    void shouldSealOnlyClosedTargetsOfTheSameItemAndKeepGapsOutOfTheResultList() {
        pinForNotification();
        var result = UUID.randomUUID();
        target.close("first", answer(), result, null, Instant.EPOCH);
        var gap = new ReviewTarget(run, 6, 8, 9, 15L, "REVIEWER");
        var all = List.of(target, gap);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        review.end(ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_INCOMPLETE, Instant.EPOCH);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        gap.close("second", RuntimeProtocol.object(), null, "INVALID_ANSWER", Instant.EPOCH);
        var manifest = review.getRuntimeManifestId();
        review.setRuntimeManifestId(null);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        review.setRuntimeManifestId(UUID.randomUUID());
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        review.setRuntimeManifestId(manifest);
        var seal = ResultNotificationAccess.seal(review, all).orElseThrow();
        assertThat(seal.results()).containsExactly(result);
        assertThat(seal.completedAt()).isEqualTo(Instant.EPOCH);
        assertThat(seal.revision()).isEqualTo("head");
        assertThatThrownBy(() -> seal.results().clear()).isInstanceOf(UnsupportedOperationException.class);
        var foreign = new ReviewTarget(run, 5, 6, 10, 13L, "AUTHOR");
        foreign.close("other", answer(), UUID.randomUUID(), null, Instant.EPOCH);
        assertThat(ResultNotificationAccess.seal(review, List.of(target, foreign)))
                .isEmpty();
        var otherWorkspace =
                new ReviewRun(8, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var other = new ReviewTarget(otherWorkspace, 5, 6, 9, 13L, "AUTHOR");
        other.close("third", answer(), UUID.randomUUID(), null, Instant.EPOCH);
        assertThat(ResultNotificationAccess.seal(review, List.of(target, other)))
                .isEmpty();
        var erased = new ReviewTarget(run, 6, 8, 9, 15L, "REVIEWER");
        erased.close("fourth", answer(), UUID.randomUUID(), null, Instant.EPOCH);
        ReflectionTestUtils.setField(erased, "closure", null);
        assertThat(ResultNotificationAccess.seal(review, List.of(erased, target)))
                .contains(seal);
        assertThat(ResultNotificationAccess.seal(review, List.of(erased, gap))).isEmpty();
        review.setAudience(ReviewAudience.BOARD);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        review.setAudience(ReviewAudience.PERSONAL);
        review.setOrigin(ReviewOrigin.BACKFILL);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
        review.setKind(ReviewKind.TRIAL);
        review.setOrigin(ReviewOrigin.TRIAL);
        assertThat(ResultNotificationAccess.seal(review, all)).isEmpty();
    }

    @Test
    void shouldNeverOfferAnEarlyResultOfACancelledReviewToSharedWork() {
        pinForNotification();
        target.close("first", answer(), UUID.randomUUID(), null, Instant.EPOCH);
        review.end(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED_BY_ADMIN, Instant.EPOCH);
        assertThat(ResultNotificationAccess.seal(review, List.of(target))).isEmpty();
    }

    private void seal(List<ReviewTarget> selected, List<ReviewItem> members) {
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(selected);
        when(items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(7, review.getId()))
                .thenReturn(members);
        var locked = new RunAuthority.Locked(review, run, selected, Map.of(), Set.of());
        assertThat(outcomes.reconcile(locked, "finished")).isTrue();
    }

    @Test
    void shouldNeverRestartAnAcknowledgedRunAfterRuntimeStorageLoss() {
        var locked = selected();
        run.acknowledge(Instant.EPOCH);
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target));
        assertThat(outcomes.reconcile(locked, "absent")).isTrue();
        assertThat(target.getReason()).isEqualTo("UNAVAILABLE");
        assertThat(run.getEndedAt()).isNotNull();
    }

    @Test
    void shouldStopAnAcknowledgedRunWhenConsentIsWithdrawnButIgnoreALateTransportError() {
        run.acknowledge(Instant.EPOCH);
        review.setRuntimePin(RuntimeProtocol.object());
        when(runs.review(7, run.getRunId())).thenReturn(Optional.of(review.getId()));
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target));
        outcomes.fail(7, run.getRunId(), "WORKFLOW_FAILED");
        assertThat(run.getEndedAt()).isNull();
        outcomes.fail(7, run.getRunId(), "WITHHELD");
        assertThat(target.getReason()).isEqualTo("WITHHELD");
        assertThat(run.getEndedAt()).isNotNull();
        verify(controls).stop(review, run);
        verify(payments).stopWaiting(7, run.getRunId());
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void shouldRefuseToReplayAnOfficialClosureAfterItsResultWasErased() {
        var body = answer();
        target.close(RuntimeProtocol.digest(body), body, null, null, Instant.EPOCH);
        var locked = selected();
        assertThatThrownBy(() -> outcomes.close(locked, body, evidence))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("gone");
        verifyNoInteractions(events, admission);
    }
}
