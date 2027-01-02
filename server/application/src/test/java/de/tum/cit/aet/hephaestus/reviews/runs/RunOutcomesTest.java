package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.QuoteWriters;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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
    private final CheckAdmission admission = mock(CheckAdmission.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final ReviewItem reviewItem = ReviewItem.builder().build();
    private final ReviewWorkflows workflows = mock(ReviewWorkflows.class);
    private final ReviewClosure closure = mock(ReviewClosure.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final FeedbackModeQuery modes = mock(FeedbackModeQuery.class);
    private final RuntimeControls controls = mock(RuntimeControls.class);
    private final RuntimePayments payments = mock(RuntimePayments.class);
    private final RunSections sections = new RunSections(List.of(new SourceSections() {
        @Override
        public Map<SourceKind, String> sections() {
            return Map.of(new SourceKind("scm.linked"), "closes");
        }

        @Override
        public Map<SourceKind, String> rest() {
            return Map.of();
        }
    }));
    private final EmergencyStop stop = mock(EmergencyStop.class);
    private final CriterionChecks answers = mock(CriterionChecks.class);
    private final RunOutcomes outcomes = new RunOutcomes(
            mock(OwnerScope.class),
            runs,
            targets,
            reviews,
            items,
            workflows,
            closure,
            events,
            Clock.systemUTC(),
            controls,
            payments,
            new RunAdmission(practices, items, modes, admission, json, Clock.systemUTC(), mock()),
            answers,
            stop);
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
            sections,
            cited -> CapturedTextProbe.Presence.GONE,
            List.of(),
            PinnedEvidence.Reads.empty());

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
        return locked(List.of(target), Map.of(5L, snapshot), _ -> false);
    }

    private RunAuthority.Locked locked(
            List<ReviewTarget> selected, Map<Long, ReviewAssignmentSnapshot> assignments, Predicate<Long> withheld) {
        return new RunAuthority.Locked(
                review,
                run,
                new ItemRef(7, 9, new ItemKind("github.pull_request"), null),
                Set.of(13L),
                List.of(),
                selected,
                assignments,
                Set.of(),
                withheld);
    }

    private ObjectNode answer() {
        var body = (ObjectNode) json.readTree("""
            {"kind":"check","coverage":[{"step":"judge","receipts":[]}],
             "judgment":{"outcome":"MET","summary":"Confirmed","evidence":[{"kind":"observed","statement":"Exact",
             "quotes":[{"source":"a","revision":"r1","from":1,"to":1,"quote":"exact"}]}]}}
            """);
        return body.put("target", target.getId().toString());
    }

    @Test
    void shouldKeepTheSearchOnTheProblemThatHasNoQuote() {
        var assignment = selected().assignment(target);
        var source = new SourceKind("scm.linked");
        when(assignment.practice().reads()).thenReturn(List.of(new PinnedPractice.Read(source, ReadNeed.REQUIRED)));
        var judgment = json.readTree("""
            {"outcome":"NOT_MET","summary":"Two problems","findings":[
             {"kind":"missing","statement":"No reference","severity":"MINOR","scope":"closes",
              "expected":"closes","search":{"query":{"op":"follow","relation":"closes"}},"quotes":[]},
             {"kind":"observed","statement":"An unrelated issue","severity":"MAJOR",
              "quotes":[{"source":"a","revision":"r1","from":1,"to":1,"quote":"exact"}]}]}
            """);
        var check = evidence.candidate(target, assignment, judgment);
        var missing = check.problems().getFirst();
        assertThat(missing.citations()).isEmpty();
        var basis = json.valueToTree(missing.basis());
        assertThat(basis.path("type").asString()).isEqualTo("state");
        assertThat(basis.at("/search/consulted/0").asString()).isEqualTo(source.value());
        assertThat(basis.at("/search/lookedFor").asString()).isEqualTo("closes");
        assertThat(basis.at("/search/boundary").asString()).isEqualTo("closes");
        assertThat(json.valueToTree(check.problems().getLast().basis()).has("search"))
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
        try (var logged = new LogCapture(RunOutcomes.class)) {
            outcomes.close(locked, body, evidence);
            outcomes.close(locked, body, evidence);
            assertThat(logged.events("practice_review.practice_without_result"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("practice.id", "5")
                            .containsEntry("runtime.reason", reason));
        }
        assertThat(target.getReason()).isEqualTo(reason);
        assertThat(reviewItem.getAttemptedAt())
                .as("the practice ended without a check")
                .isNotNull();
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @ParameterizedTest
    @CsvSource({
        "record:complete,                     commits",
        "record:complete commits:unavailable, commits",
        "record:complete commits:partial,     commits",
        "commits:complete,                    record",
        "record:complete commits:complete,    ''",
        "record:complete commits:complete:search, commits",
        "record:complete commits:complete:all, ''",
        "record:complete commits:complete:follow, commits",
        "record:complete commits:complete:outgoing, ''",
        "record:complete commits:complete:incoming, commits",
        "record:complete commits:complete:find, commits",
        "record:complete commits:complete:key, commits",
        "record:complete commits:complete:other, commits",
        "record:complete commits:complete:cursor, commits",
    })
    void shouldNameEachNeededSectionThatNoStepReadWhole(String reads, String unread) {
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
        for (var read : reads.split(" ", -1)) {
            var parts = read.split(":", -1);
            var receipt = receipts.addObject().put("scope", parts[0]).put("status", parts[1]);
            receipt.putObject("pin").put("work", "7");
            var query = receipt.putObject("query")
                    .put("op", "open")
                    .put("item", "7")
                    .put("partType", parts[0]);
            if (parts.length > 2) {
                switch (parts[2]) {
                    case "outgoing", "incoming" -> {
                        // A relation starts at the item.
                        query.remove("partType");
                        query.put("op", "follow")
                                .put("relation", parts[0])
                                .put("incoming", "incoming".equals(parts[2]));
                    }
                    case "all" -> query.put("op", "search").put("text", "");
                    case "other" -> query.put("item", "8");
                    case "cursor" -> receipt.put("cursor", "next");
                    case "key" -> query.put("partKey", "file");
                    default -> query.put("op", parts[2]);
                }
            }
        }

        assertThat(String.join(
                        " ",
                        new RunJudgment(
                                        Map.of(),
                                        accounts,
                                        split,
                                        CapturedTextProbe.NONE,
                                        List.of(),
                                        PinnedEvidence.Reads.empty())
                                .unread(assignment, body)))
                .isEqualTo(unread);
    }

    @Test
    void shouldKeepAnOfficialResultAndNotifyItsPersonOnceAcrossReplays() {
        var check = ReviewCheck.builder().id(UUID.randomUUID()).build();
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new CheckAdmission.Admitted(check, List.of()));
        var locked = selected();
        var body = answer();
        var first = outcomes.close(locked, body, evidence);
        assertThat(first.path("closure").has("readers")).isFalse();
        assertThat(first.path("closure").path("id").asString())
                .isEqualTo(check.getId().toString());
        assertThat(outcomes.close(locked, body, evidence)).isEqualTo(first);
        body.put("kind", "unchecked");
        assertThatThrownBy(() -> outcomes.close(locked, body, evidence)).isInstanceOf(IllegalArgumentException.class);
        verify(admission)
                .admit(
                        eq(7L),
                        eq(review),
                        argThat(closed -> target.getId().equals(closed.targetId())
                                && "default".equals(closed.workflowKey())
                                && closed.captured().equals(evidence.captured())
                                // The person of the target, and not the person who asked for the review.
                                && About.account(13, "AUTHOR")
                                        .equals(closed.candidate().about())),
                        any());
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(admission, events);
    }

    /** A check can arrive between the stop of its review and the close of its target. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreNoResultOnceItsReviewIsStoppedOrItsRunEnded(boolean stopped) {
        var locked = selected();
        if (stopped) review.requestCancel();
        else run.record(1, "finished", Instant.EPOCH);

        assertThatThrownBy(() -> outcomes.close(locked, answer(), evidence)).hasMessage("stale");

        assertThat(target.getClosedAt()).isNull();
        verifyNoInteractions(admission, events);
    }

    @Test
    void shouldStoreNoResultAboutAPersonWhoIsWithheldAndAnswerAReplayTheSameWay() {
        var selected = selected();
        var locked = locked(List.of(target), selected.assignments(), Long.valueOf(13)::equals);
        var body = answer().put("review", review.getId().toString());

        var first = outcomes.close(locked, body, evidence);

        assertThat(first.path("closure").propertyNames())
                .containsExactlyInAnyOrder("review", "target", "kind", "reason");
        assertThat(first.at("/closure/kind").asString()).isEqualTo("unchecked");
        assertThat(first.at("/closure/reason").asString()).isEqualTo("WITHHELD");
        assertThat(target.getCheckId()).isNull();
        assertThat(target.getReason()).isEqualTo("WITHHELD");
        assertThat(target.getClosure()).isNotNull();
        assertThat(Objects.requireNonNull(target.getClosure()).has("judgment")).isFalse();
        // The person may be reviewed again when the engine repeats its call. The stored end stands.
        assertThat(outcomes.close(selected, body, evidence)).isEqualTo(first);
        verifyNoInteractions(admission);
    }

    @Test
    void shouldKeepTheFeedbackModeOfTheFirstCheck() {
        when(admission.admit(eq(7L), eq(review), any(), any()))
                .thenReturn(new CheckAdmission.Admitted(
                        ReviewCheck.builder().id(UUID.randomUUID()).build(), List.of()));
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
                .thenReturn(new CheckAdmission.Admitted(
                        ReviewCheck.builder().id(UUID.randomUUID()).build(), List.of()));
        var selected = selected();
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var otherPractice = new ReviewTarget(run, 8, 10, 9, 15L, "AUTHOR");
        var locked = locked(List.of(target, other, otherPractice), selected.assignments(), _ -> false);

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
    void shouldKeepATrialInItsReportWithoutPublishingOrWritingACheck() {
        review.setKind(ReviewKind.TRIAL);
        review.setOrigin(ReviewOrigin.TRIAL);
        var reply = outcomes.close(selected(), answer(), evidence);
        assertThat(reply.path("kind").asString()).isEqualTo("trial");
        assertThat(review.getReport()).isNotNull();
        assertThat(target.getCheckId()).isNull();
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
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
                sections,
                CapturedTextProbe.NONE,
                List.of(),
                PinnedEvidence.Reads.empty());
        var judgment = answer().required("judgment");
        ((ObjectNode) judgment.at("/evidence/0/quotes/0")).put("to", 2).put("quote", "one\ntwo");
        var check = proof.candidate(target, selected().assignment(target), judgment);
        assertThat(check.evidence().citations().getFirst().quote()).isEqualTo("one\n    two");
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
        return new RunJudgment(
                        Map.of("a", entry),
                        accounts,
                        sections,
                        CapturedTextProbe.NONE,
                        List.of(),
                        PinnedEvidence.Reads.empty())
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
                sections,
                CapturedTextProbe.NONE,
                List.of(),
                PinnedEvidence.Reads.empty());
        var check = proof.candidate(target, selected().assignment(target), answer().required("judgment"));
        assertThat(check.evidence().citations())
                .singleElement()
                .extracting(EvidenceCitation::writers)
                .isEqualTo(new QuoteWriters(
                        List.of(SourceDependencies.writer(linked), SourceDependencies.writer(unlinked)), List.of(77L)));
    }

    @Test
    void shouldCloseAnUnreportedTargetOnceAndLeaveAnAcceptedSiblingIntact() {
        review.setKind(ReviewKind.TRIAL);
        var selected = selected();
        var check = UUID.randomUUID();
        target.close("first", answer(), check, null, Instant.EPOCH);
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var both = List.of(target, other);
        var locked = locked(both, selected.assignments(), _ -> false);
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
        assertThat(target.getCheckId()).isEqualTo(check);
        verify(entityManager).persist(any(RunEvent.class));
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(false));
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
    void shouldRecoverAfterLosingTheStartReplyAndThenTheEndEventWithoutLosingACheck() {
        review.setKind(ReviewKind.TRIAL);
        var selected = selected();
        var check = UUID.randomUUID();
        target.close("first", answer(), check, null, Instant.EPOCH);
        var other = new ReviewTarget(run, 5, 6, 9, 15L, "AUTHOR");
        var both = List.of(target, other);
        var locked = locked(both, selected.assignments(), _ -> false);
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
        assertThat(target.getCheckId()).isEqualTo(check);
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(false));
        verifyNoInteractions(admission);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verifyNoMoreInteractions(events);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAllRunsOnReplacementOrCancellationAndKeepAnAcceptedCheck(boolean replaced) {
        review.setKind(ReviewKind.TRIAL);
        var sibling =
                new ReviewRun(7, review.getId(), json.createObjectNode(), json.createArrayNode(), null, Instant.EPOCH);
        var other = new ReviewTarget(sibling, 8, 10, 9, 15L, "AUTHOR");
        var open = ReviewItem.builder().practiceId(8).itemId(9).build();
        when(items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(7, review.getId()))
                .thenReturn(List.of(open));
        var check = UUID.randomUUID();
        if (!replaced) target.close("first", answer(), check, null, Instant.EPOCH);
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
            assertThat(target.getCheckId()).isEqualTo(check);
            assertThat(target.getReason()).isNull();
        }
        verifyNoInteractions(admission, closure);
        verify(events).publishEvent(new RunUpdates.Change(7, run.getRunId()));
        verify(events).publishEvent(new RunUpdates.Change(7, sibling.getRunId()));
        verifyNoMoreInteractions(events);
    }

    /** The stop refuses the calls of a run, so the run can end itself before the stop ends its review. */
    @Test
    void shouldNameTheEmergencyStopWhenItStoppedTheRunBeforeEveryWorkflowHadAnAnswer() {
        assertThat(review.start(Instant.EPOCH)).isTrue();
        when(stop.lastOn()).thenReturn(Instant.EPOCH.plusSeconds(1));

        sealWith(new ReviewWorkflows.Selected("default", 3, ReviewWorkflowState.WITHHELD, "STOPPED"));

        verify(closure)
                .close(eq(review), eq(ReviewStatus.CANCELLED), eq(ReviewStopReason.EMERGENCY_STOP), any(), eq(false));
    }

    @Test
    void shouldCompleteAReviewOnlyWhenEachWorkflowAnsweredEverything() {
        when(answers.any(7, review.getId())).thenReturn(true);
        sealWith(
                new ReviewWorkflows.Selected("default", 3, ReviewWorkflowState.ANSWERED, null),
                new ReviewWorkflows.Selected("tests", 4, ReviewWorkflowState.ANSWERED, null));
        verify(closure).close(eq(review), eq(ReviewStatus.COMPLETE), isNull(), any(), eq(true));
    }

    @ParameterizedTest
    @CsvSource({"ANSWERED,UNAVAILABLE", "WITHHELD,BOT_AUTHOR", "OPEN,"})
    void shouldCallAReviewPartialWhenAWorkflowLeftSomethingOpen(ReviewWorkflowState state, @Nullable String reason) {
        when(answers.any(7, review.getId())).thenReturn(true);
        sealWith(
                new ReviewWorkflows.Selected("default", 3, ReviewWorkflowState.ANSWERED, null),
                new ReviewWorkflows.Selected("tests", 4, state, reason));
        verify(workflows, times(state == ReviewWorkflowState.OPEN ? 1 : 0))
                .withhold(7, review.getId(), "tests", "NO_RESULT");
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(true));
    }

    private void sealWith(ReviewWorkflows.Selected... selected) {
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(workflows.of(7, review.getId())).thenReturn(List.of(selected));
        assertThat(outcomes.reconcile(locked(List.of(), Map.of(), _ -> false), "finished"))
                .isTrue();
    }

    @Test
    void shouldGiveAWorkflowTheReasonOfItsRunThatEndedWithoutAnAnswer() {
        when(workflows.withhold(7, review.getId(), "default", "WORKFLOW_FAILED"))
                .thenReturn(true);
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(workflows.of(7, review.getId()))
                .thenReturn(List.of(
                        new ReviewWorkflows.Selected("default", 3, ReviewWorkflowState.WITHHELD, "WORKFLOW_FAILED")));
        try (var logged = new LogCapture(RunOutcomes.class)) {
            outcomes.reconcile(locked(List.of(), Map.of(), _ -> false), "failed");
            assertThat(logged.events("practice_review.workflow_without_answer"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("workflow.key", "default")
                            .containsEntry("runtime.reason", "WORKFLOW_FAILED"));
        }
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(false));
    }

    /** The end of the Review gives its own reason to what is open, so a cancelled run must not give another one. */
    @Test
    void shouldLeaveTheOpenWorkflowsOfACancelledReviewToItsEnd() {
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));

        outcomes.canceled(new ReviewCancellationRequested(review.getId(), 7, ReviewStopReason.REPLACED));

        assertThat(run.getEndedAt()).isNotNull();
        verifyNoInteractions(workflows, closure);
    }

    @ParameterizedTest
    @EnumSource(ReviewAudience.class)
    void shouldReportAnUnassignedItemEvenWhenEverySelectedTargetFinished(ReviewAudience audience) {
        review.setKind(ReviewKind.TRIAL);
        review.setAudience(audience);
        var item = ReviewItem.builder().practiceId(5).itemId(10).build();
        target.close("checked", json.createObjectNode().put("kind", "checked"), null, null, Instant.EPOCH);
        seal(List.of(target), List.of(item));
        assertThat(item.getReason()).isEqualTo("NO_RESULT");
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepEachItemsOwnReasonRegardlessOfTargetOrder(boolean reverse) {
        review.setKind(ReviewKind.TRIAL);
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
        verify(closure)
                .close(
                        eq(review),
                        eq(ReviewStatus.PARTIAL),
                        eq(ReviewStopReason.EXECUTION_INCOMPLETE),
                        any(),
                        eq(false));
    }

    private void seal(List<ReviewTarget> selected, List<ReviewItem> members) {
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(selected);
        when(items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(7, review.getId()))
                .thenReturn(members);
        var locked = locked(selected, Map.of(), _ -> false);
        assertThat(outcomes.reconcile(locked, "finished")).isTrue();
    }

    @Test
    void shouldNeverRestartAnAcknowledgedRunAfterRuntimeStorageLoss() {
        review.setKind(ReviewKind.TRIAL);
        var locked = selected();
        run.acknowledge(Instant.EPOCH);
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target));
        assertThat(outcomes.reconcile(locked, "absent")).isTrue();
        assertThat(target.getReason()).isEqualTo("UNAVAILABLE");
        assertThat(run.getEndedAt()).isNotNull();
    }

    @Test
    void endsOnlyAnUnacknowledgedStartAfterFiveFailedAttempts() {
        review.setKind(ReviewKind.TRIAL);
        when(runs.review(7, run.getRunId())).thenReturn(Optional.of(review.getId()));
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target));
        for (int attempt = 1; attempt < 5; attempt++) {
            assertThat(outcomes.fail(7, run.getRunId(), RunOutcomes.START_UNCONFIRMED))
                    .isFalse();
            assertThat(run.getEndedAt()).isNull();
            assertThat(run.getStartAttempts()).isEqualTo(attempt);
        }
        assertThat(outcomes.fail(7, run.getRunId(), RunOutcomes.START_UNCONFIRMED))
                .isTrue();
        assertThat(run.getEndedAt()).isNotNull();
        assertThat(run.getStartAckAt()).isNull();
        assertThat(target.getReason()).isEqualTo("START_UNCONFIRMED");
        assertThat(outcomes.fail(7, run.getRunId(), RunOutcomes.START_UNCONFIRMED))
                .isFalse();
        verify(payments).stopWaiting(7, run.getRunId());
    }

    @Test
    void shouldStopAnAcknowledgedRunWhenConsentIsWithdrawnButIgnoreALateTransportError() {
        review.setKind(ReviewKind.TRIAL);
        run.acknowledge(Instant.EPOCH);
        review.setRuntimePin(RuntimeProtocol.object());
        when(runs.review(7, run.getRunId())).thenReturn(Optional.of(review.getId()));
        when(reviews.lockByIdAndWorkspaceId(review.getId(), 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(runs.findByWorkspaceIdAndReviewId(7, review.getId())).thenReturn(List.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, review.getId())).thenReturn(List.of(target));
        assertThat(outcomes.fail(7, run.getRunId(), RunOutcomes.START_UNCONFIRMED))
                .isFalse();
        assertThat(run.getStartAttempts()).isZero();
        outcomes.fail(7, run.getRunId(), "WORKFLOW_FAILED");
        assertThat(run.getEndedAt()).isNull();
        try (var logged = new LogCapture(RunOutcomes.class)) {
            outcomes.fail(7, run.getRunId(), "WITHHELD");
            assertThat(logged.events("practice_review.practice_without_result"))
                    .singleElement()
                    .satisfies(event -> assertThat(event).containsEntry("runtime.reason", "WITHHELD"));
        }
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
