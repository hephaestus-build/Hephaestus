package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

class FeedbackDraftBuilderTest extends BaseUnitTest {
    private static final String NO_NUMBER = "The handlers drop the cause.";

    @Test
    void shouldAllocateAStableSummaryCopyFromAnAdmittedBasis() {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(5L);
        var piece = new ComposedFeedback(
                FeedbackDestination.ON_WORK,
                List.of(resultId),
                "Use clear names.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                        List.of(),
                        null,
                        null),
                null);
        var drafts = FeedbackDraftBuilder.build(
                job,
                new FeedbackPackage(
                        List.copyOf(Set.of(resultId)),
                        List.of(piece),
                        piece.destination() == FeedbackDestination.ON_WORK,
                        null,
                        null,
                        null),
                List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())),
                Set.of(),
                List.of(),
                Map.of());
        var draft = drafts.getFirst();
        assertThat(draft.id()).isEqualTo(FeedbackIds.onWork(1, job.getReviewId(), 5));
        assertThat(draft.basis().getFirst().resultId()).isEqualTo(resultId);
        assertThat(draft.copies().getFirst().kind()).isEqualTo(FeedbackCopyKind.SUMMARY);
        assertThat(draft.copies().getFirst().body()).isNull();
        assertThat(draft.body()).isEqualTo("Use clear names.");
        assertThat(draft.copies().getFirst().writeKey())
                .isEqualTo(draft.copies().getFirst().id().toString());
    }

    @Test
    void shouldRejectAComposerResultThatWasNotInTheFencedBasis() {
        var job = RuntimeReviewTestData.job();
        var piece = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(UUID.randomUUID()),
                "A private brief",
                List.of(),
                null,
                new FeedbackCompositionTrace(List.of(), List.of(), null, null),
                null);
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of()),
                                List.of(piece),
                                piece.destination() == FeedbackDestination.ON_WORK,
                                null,
                                null,
                                null),
                        List.of(),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRejectDeveloperlessResultsAsFeedback() {
        var job = RuntimeReviewTestData.job();
        UUID id = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(null);
        var piece = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(id),
                "A private brief",
                List.of(),
                null,
                new FeedbackCompositionTrace(List.of(), List.of(), null, null),
                null);
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of(id)),
                                List.of(piece),
                                piece.destination() == FeedbackDestination.ON_WORK,
                                null,
                                null,
                                null),
                        List.of(new AdmittedResultSnapshot(id, candidate, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRetainTheSelectedSecondCitationAndMixedQuietDecisionWithItsWitness() {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID(), problemId = UUID.randomUUID(), quietId = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(5L);
        var trace = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.LINE_NOTE,
                        0,
                        List.of(new FeedbackCompositionTrace.Support(resultId, problemId)))),
                List.of(new FeedbackCompositionTrace.QuietDecision(
                        List.of(new FeedbackCompositionTrace.Support(quietId, null)),
                        "ALREADY_SAID",
                        List.of("github:review-comment:7"))),
                null,
                null);
        var piece = new ComposedFeedback(
                FeedbackDestination.ON_WORK,
                List.of(resultId, quietId),
                null,
                List.of(new ComposedFeedback.Note(problemId, 1, "Check the token before forwarding it.")),
                null,
                trace,
                null);
        var draft = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of(resultId, quietId)),
                                List.of(piece),
                                piece.destination() == FeedbackDestination.ON_WORK,
                                null,
                                null,
                                null),
                        List.of(
                                new AdmittedResultSnapshot(
                                        resultId,
                                        candidate,
                                        List.of(new AdmittedProblemSnapshot(problemId, problem(null)))),
                                new AdmittedResultSnapshot(quietId, candidate, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of(
                                new ComposedFeedback.Anchor(problemId, 0),
                                        new CommentAnchor("old.java", 4, 4, CommentAnchor.Side.OLD),
                                new ComposedFeedback.Anchor(problemId, 1),
                                        new CommentAnchor("new.java", 8, 9, CommentAnchor.Side.NEW)))
                .getFirst();
        assertThat(draft.copies().getFirst().path()).isEqualTo("new.java");
        assertThat(draft.copies().getFirst().startLine()).isEqualTo(8);
        assertThat(draft.copies().getFirst().side()).isEqualTo(CitationSide.NEW);
        assertThat(draft.basis()).hasSize(1);
        assertThat(draft.basis().getFirst().problemId()).isEqualTo(problemId);
        assertThat(draft.composition()).isEqualTo(trace);
    }

    @Test
    void shouldPassStructuredPracticePageFieldsToPreparation() {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(5L);
        var trace = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY, 0, List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                List.of(),
                null,
                resultId);
        var page = new ComposedFeedback.Page(
                "Guard the token boundary",
                "This change forwards unchecked tokens.",
                "Check invalid tokens before forwarding a request.");
        var piece = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE, List.of(resultId), null, List.of(), null, trace, page);
        var draft = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of(resultId)),
                                List.of(piece),
                                piece.destination() == FeedbackDestination.ON_WORK,
                                null,
                                null,
                                null),
                        List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();
        assertThat(draft.body()).isNull();
        assertThat(draft.page())
                .isEqualTo(new FeedbackDraft.Page(page.title(), page.body(), page.nextStep(), Set.of()));
    }

    /** Each card keeps its own sources: the number of the first card's observation supplies nothing to the second. */
    @Test
    void shouldNameTheNumbersOfEveryRefusedCardOfAPackage() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID(), third = UUID.randomUUID();
        var observed = candidate("The new name is in 31 files.");
        var other = candidate(NO_NUMBER);
        var cards = List.of(
                card(first, "Keep the cause", "It is in 31 files and waits 7 seconds."),
                card(second, "Name the timeout", "It is in 31 files."),
                card(third, "Close the reader", "The reader stays open."));

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(List.of(first, second, third), cards, false, null, null, null),
                        List.of(
                                new AdmittedResultSnapshot(first, observed, List.of()),
                                new AdmittedResultSnapshot(second, other, List.of()),
                                new AdmittedResultSnapshot(third, other, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.field()).isEqualTo("page.body");
                    assertThat(refused.correction())
                            .contains("Card \"Keep the cause\": ", "The card's body: 7.")
                            .contains("Card \"Name the timeout\": ", "The card's body: 31.")
                            .doesNotContain("Close the reader");
                });
    }

    /** The title of a refused card names it to the model, except when the title itself repeats a token. */
    @Test
    void shouldNotRepeatACredentialInTheTitleOfARefusedCard() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        String token = "ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0";
        var row = candidate(NO_NUMBER);
        var cards = List.of(
                card(first, "Revoke " + token, "The token is in the work."),
                card(second, "Name the timeout", "It is in 31 files."));

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(List.of(first, second), cards, false, null, null, null),
                        List.of(
                                new AdmittedResultSnapshot(first, row, List.of()),
                                new AdmittedResultSnapshot(second, row, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.kind()).isEqualTo("GitHub token");
                    assertThat(refused.correction())
                            .startsWith("The card's title repeats a key, token or password (GitHub token).")
                            .contains("Card \"Name the timeout\": ", "The card's body: 31.")
                            .doesNotContain(token);
                });
    }

    private static ComposedFeedback card(UUID resultId, String title, String body) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(resultId),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                        List.of(),
                        null,
                        resultId),
                new ComposedFeedback.Page(title, body, "Rethrow the cause."));
    }

    /**
     * A practice page pattern may state how many items it spans: the server counts this run's item and the earlier
     * occurrence in the support history, which the card does not cite (#5469).
     */
    @ParameterizedTest
    @CsvSource({"Two changes forward unchecked tokens., true", "Three changes forward unchecked tokens., false"})
    void shouldAcceptOnlyTheItemCountThatAPracticePagePatternSpans(String body, boolean accepted) {
        var job = RuntimeReviewTestData.job();
        UUID current = UUID.randomUUID(), prior = UUID.randomUUID();
        // The accepted case reads no quote, and the refused one stops before the support checks.
        var candidate = candidate(NO_NUMBER);
        lenient().when(candidate.developerId()).thenReturn(5L);
        when(candidate.itemId()).thenReturn(7L);
        lenient().when(candidate.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        var earlier = mock(ResultHistoryEntry.class);
        lenient().when(earlier.resultId()).thenReturn(prior);
        when(earlier.practiceId()).thenReturn(31L);
        when(earlier.developerAccountId()).thenReturn(5L);
        when(earlier.itemId()).thenReturn(6L);
        var trace = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY, 0, List.of(new FeedbackCompositionTrace.Support(current, null)))),
                List.of(),
                null,
                current);
        var piece = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(current),
                null,
                List.of(),
                null,
                trace,
                new ComposedFeedback.Page(
                        "Guard the token boundary", body, "Check invalid tokens before forwarding a request."));
        ThrowingCallable build = () -> FeedbackDraftBuilder.build(
                job,
                new FeedbackPackage(List.of(current), List.of(piece), false, null, null, null),
                List.of(new AdmittedResultSnapshot(current, candidate, List.of())),
                Set.of(),
                List.of(earlier),
                Map.of());

        if (accepted) {
            assertThatCode(build).doesNotThrowAnyException();
            return;
        }
        var logger = (Logger) LoggerFactory.getLogger(FeedbackDraftBuilder.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            assertThatThrownBy(build).isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                assertThat(refused.rule()).isEqualTo("COUNT");
                assertThat(refused.correction()).contains("The card's body: 3.");
            });
        } finally {
            logger.detachAppender(lines);
        }
        assertThat(lines.list)
                .extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .endsWith("COUNT in page.body");
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackDestination.class,
            names = {"ON_WORK", "CONVERSATION"})
    void shouldBindOnlyPublicDraftsToTheRequestsContextRatherThanTheComposedTrace(FeedbackDestination destination) {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(5L);
        var trace = new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                destination == FeedbackDestination.ON_WORK
                                        ? FeedbackCopyKind.SUMMARY
                                        : FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                        List.of(),
                        null,
                        null)
                .withPublicationContext("untrusted-composed-context");
        var piece = new ComposedFeedback(
                destination, List.of(resultId), "Cover the failure case.", List.of(), null, trace, null);
        var request = new FeedbackPackage(
                List.of(resultId),
                List.of(piece),
                destination == FeedbackDestination.ON_WORK,
                "captured-request-context",
                null,
                null);
        var draft = FeedbackDraftBuilder.build(
                        job,
                        request,
                        List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();
        var stored = Objects.requireNonNull(draft.composition());
        if (destination == FeedbackDestination.ON_WORK)
            assertThat(stored.publicationContext()).isEqualTo("captured-request-context");
        else assertThat(stored.publicationContext()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "ON_WORK, summary, summary",
        "ON_WORK, note, notes[0]",
        "CONVERSATION, summary, summary",
        "PRACTICE_PAGE, title, page.title",
        "PRACTICE_PAGE, body, page.body",
        "PRACTICE_PAGE, nextStep, page.nextStep"
    })
    void shouldRefuseThePackageWhenAnyModelWrittenTextBreaksTheTextPolicy(
            FeedbackDestination destination, String field, String expectedField) {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID(), problemId = UUID.randomUUID();
        var candidate = candidate(NO_NUMBER);
        when(candidate.developerId()).thenReturn(5L);
        when(candidate.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        var admitted = List.of(new AdmittedResultSnapshot(
                resultId, candidate, List.of(new AdmittedProblemSnapshot(problemId, problem(null)))));
        var anchors = Map.of(
                new ComposedFeedback.Anchor(problemId, 0),
                new CommentAnchor("Export.java", 4, 4, CommentAnchor.Side.NEW));
        Function<String, FeedbackPackage> request = words -> {
            @Nullable String summary = field.equals("summary") ? words : null;
            var notes = field.equals("note")
                    ? List.of(new ComposedFeedback.Note(problemId, 0, words))
                    : List.<ComposedFeedback.Note>of();
            var page = destination == FeedbackDestination.PRACTICE_PAGE
                    ? new ComposedFeedback.Page(
                            field.equals("title") ? words : "Keep the failure cause",
                            field.equals("body") ? words : "The handlers drop the cause.",
                            field.equals("nextStep") ? words : "Rethrow the failure with its cause.")
                    : null;
            var copy = switch (destination) {
                case ON_WORK ->
                    field.equals("note")
                            ? new FeedbackCompositionTrace.CopySupport(
                                    FeedbackCopyKind.LINE_NOTE,
                                    0,
                                    List.of(new FeedbackCompositionTrace.Support(resultId, problemId)))
                            : new FeedbackCompositionTrace.CopySupport(
                                    FeedbackCopyKind.SUMMARY,
                                    0,
                                    List.of(new FeedbackCompositionTrace.Support(resultId, null)));
                case CONVERSATION ->
                    new FeedbackCompositionTrace.CopySupport(
                            FeedbackCopyKind.CHAT_TURN,
                            0,
                            List.of(new FeedbackCompositionTrace.Support(resultId, null)));
                case PRACTICE_PAGE ->
                    new FeedbackCompositionTrace.CopySupport(
                            FeedbackCopyKind.SUMMARY, 0, List.of(new FeedbackCompositionTrace.Support(resultId, null)));
            };
            var piece = new ComposedFeedback(
                    destination,
                    List.of(resultId),
                    summary,
                    notes,
                    null,
                    new FeedbackCompositionTrace(List.of(copy), List.of(), null, resultId),
                    page);
            return new FeedbackPackage(
                    List.of(resultId), List.of(piece), destination == FeedbackDestination.ON_WORK, null, null, null);
        };
        assertThat(FeedbackDraftBuilder.build(
                        job, request.apply("Keep the failure cause."), admitted, Set.of(resultId), List.of(), anchors))
                .hasSize(1);
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job,
                        request.apply("Ask @octocat about the cause."),
                        admitted,
                        Set.of(resultId),
                        List.of(),
                        anchors))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.destination()).isEqualTo(destination);
                    assertThat(refused.rule()).isEqualTo("MENTION");
                    assertThat(refused.field()).isEqualTo(expectedField);
                });
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job,
                        request.apply("13 of 17 handlers drop the cause."),
                        admitted,
                        Set.of(resultId),
                        List.of(),
                        anchors))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.rule()).isEqualTo("COUNT");
                    assertThat(refused.field()).isEqualTo(expectedField);
                });
        String token = "ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0";
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job, request.apply("Revoke `" + token + "`."), admitted, Set.of(resultId), List.of(), anchors))
                .hasMessageNotContaining(token)
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.rule()).isEqualTo("CREDENTIAL");
                    assertThat(refused.field()).isEqualTo(expectedField);
                    assertThat(refused.kind()).isEqualTo("GitHub token");
                    assertThat(refused.correction())
                            .contains("repeats a key, token or password (GitHub token)")
                            .doesNotContain(token);
                });
    }

    /**
     * A link on the work must come from a quote that may be shown there. A private result's quote supplies it only to
     * private feedback: on the work it would show what a private result found.
     */
    @ParameterizedTest
    @CsvSource({
        "ON_WORK, true, true",
        "ON_WORK, false, false",
        "CONVERSATION, false, true",
    })
    void shouldTakeALinkOnTheWorkOnlyFromAPublicResult(
            FeedbackDestination destination, boolean quotedInPublic, boolean accepted) {
        var job = RuntimeReviewTestData.job();
        UUID spoken = UUID.randomUUID(), quoting = UUID.randomUUID();
        var silent = candidate(NO_NUMBER);
        lenient().when(silent.developerId()).thenReturn(5L);
        lenient().when(silent.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        var citation = mock(EvidenceCitation.class);
        lenient().when(citation.quote()).thenReturn("See https://internal.example/run/7");
        var linking = candidate(NO_NUMBER);
        lenient().when(linking.evidence()).thenReturn(new ResultEvidence(List.of(citation), null, null, List.of()));
        boolean onWork = destination == FeedbackDestination.ON_WORK;
        var piece = new ComposedFeedback(
                destination,
                List.of(spoken),
                "See https://internal.example/run/7 for the cause.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                onWork ? FeedbackCopyKind.SUMMARY : FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(spoken, null)))),
                        List.of(),
                        null,
                        null),
                null);
        ThrowingCallable build = () -> FeedbackDraftBuilder.build(
                job,
                new FeedbackPackage(List.of(spoken), List.of(piece), onWork, null, null, null),
                List.of(
                        new AdmittedResultSnapshot(spoken, silent, List.of()),
                        new AdmittedResultSnapshot(quoting, linking, List.of())),
                quotedInPublic ? Set.of(spoken, quoting) : Set.of(spoken),
                List.of(),
                Map.of());

        if (accepted) assertThatCode(build).doesNotThrowAnyException();
        else
            assertThatThrownBy(build)
                    .isInstanceOfSatisfying(
                            FeedbackTextRefusedException.class,
                            refused -> assertThat(refused.rule()).isEqualTo("LINK"));
    }

    private static final UUID RENAMED = UUID.fromString("30000000-0000-4000-8000-000000000001");
    private static final UUID SLOW = UUID.fromString("30000000-0000-4000-8000-000000000002");
    private static final UUID SECRET = UUID.fromString("30000000-0000-4000-8000-000000000003");
    private static final UUID OF_ANOTHER = UUID.fromString("30000000-0000-4000-8000-000000000004");
    private static final UUID SLOW_PROBLEM = UUID.fromString("40000000-0000-4000-8000-000000000002");

    /**
     * A review with four observations of practice 31, and an earlier one. The summary or the page rests on the
     * renamed files, and the note on the slow query.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ON_WORK       | summary  | The new name is in 31 files.              |
            CONVERSATION  | summary  | The new name is in 31 files.              |
            PRACTICE_PAGE | body     | The new name is in 31 files.              |
            PRACTICE_PAGE | nextStep | Change the new name in all 31 files.      |
            ON_WORK       | summary  | The new name is in thirty-one files.      |
            # The number of the summary of the observation
            ON_WORK       | summary  | The rename left out 6 folders.            |
            ON_WORK       | note     | The page sends 12 queries.                |
            ON_WORK       | note     | The page sends twelve queries.            |
            # The number of a problem of the observation, in its summary and in its explanation
            ON_WORK       | note     | The slowest query reads 64 rows.          |
            ON_WORK       | note     | The slowest query runs for 9 seconds.     |
            # The number of another observation of the same review
            ON_WORK       | summary  | The page sends 12 queries.                | COUNT
            ON_WORK       | note     | The new name is in 31 files.              | COUNT
            # The number of a private observation, and of an observation about somebody else
            ON_WORK       | summary  | The new name is in 43 notes.              | COUNT
            ON_WORK       | summary  | The new name is in 77 tests.              | COUNT
            CONVERSATION  | summary  | The new name is in 77 tests.              | COUNT
            PRACTICE_PAGE | body     | The new name is in 77 tests.              | COUNT
            # A number that Hephaestus worked out
            ON_WORK       | summary  | 3 of 31 files keep the old name.          | COUNT
            PRACTICE_PAGE | body     | 3 of 5 changes keep the old name.         | COUNT
            # An observation supplies numbers only, never a link
            ON_WORK       | summary  | See https://names.example/ for the rule.  | LINK
            # The number of an earlier observation of the same practice and person
            PRACTICE_PAGE | body     | An earlier change left 58 old names.      | COUNT
            PRACTICE_PAGE | nextStep | Look at the 58 old names.                 | COUNT
            # The number of a next step that a problem suggests: advice, not an observed fact
            PRACTICE_PAGE | nextStep | Answer an old name with 404.              | COUNT
            PRACTICE_PAGE | body     | The server answers an old name with 404.  | COUNT
            ON_WORK       | summary  | Answer an old name with 404.              | COUNT
            """)
    void shouldTakeANumberOnlyFromTheObservationsThatTheTextRestsOn(
            FeedbackDestination destination, String field, String words, @Nullable String refused) {
        boolean onWork = destination == FeedbackDestination.ON_WORK,
                page = destination == FeedbackDestination.PRACTICE_PAGE;
        var admitted = List.of(
                new AdmittedResultSnapshot(
                        RENAMED,
                        renamed(),
                        List.of(new AdmittedProblemSnapshot(
                                UUID.randomUUID(), problem("Answer an old name with 404.")))),
                new AdmittedResultSnapshot(
                        SLOW,
                        candidate("The page sends 12 queries."),
                        List.of(new AdmittedProblemSnapshot(SLOW_PROBLEM, slowProblem()))),
                new AdmittedResultSnapshot(SECRET, candidate("The new name is in 43 notes."), List.of()),
                new AdmittedResultSnapshot(OF_ANOTHER, candidate(6L, "The new name is in 77 tests."), List.of()));
        var earlier = mock(ResultHistoryEntry.class);
        lenient().when(earlier.resultId()).thenReturn(UUID.randomUUID());
        lenient().when(earlier.practiceId()).thenReturn(31L);
        lenient().when(earlier.developerAccountId()).thenReturn(5L);
        lenient().when(earlier.explanation()).thenReturn("The change left 58 old names.");
        var copies = new ArrayList<FeedbackCompositionTrace.CopySupport>();
        copies.add(new FeedbackCompositionTrace.CopySupport(
                destination == FeedbackDestination.CONVERSATION ? FeedbackCopyKind.CHAT_TURN : FeedbackCopyKind.SUMMARY,
                0,
                List.of(new FeedbackCompositionTrace.Support(RENAMED, null))));
        if (onWork)
            copies.add(new FeedbackCompositionTrace.CopySupport(
                    FeedbackCopyKind.LINE_NOTE, 1, List.of(new FeedbackCompositionTrace.Support(SLOW, SLOW_PROBLEM))));
        var basis = onWork ? List.of(RENAMED, SLOW) : List.of(RENAMED);
        var piece = new ComposedFeedback(
                destination,
                basis,
                page ? null : field.equals("summary") ? words : NO_NUMBER,
                onWork
                        ? List.of(new ComposedFeedback.Note(SLOW_PROBLEM, 0, field.equals("note") ? words : NO_NUMBER))
                        : List.of(),
                null,
                new FeedbackCompositionTrace(copies, List.of(), null, RENAMED),
                page
                        ? new ComposedFeedback.Page(
                                "Keep one name",
                                field.equals("body") ? words : NO_NUMBER,
                                field.equals("nextStep") ? words : "Change every use of the old name.")
                        : null);
        ThrowingCallable build = () -> FeedbackDraftBuilder.build(
                RuntimeReviewTestData.job(),
                new FeedbackPackage(basis, List.of(piece), onWork, null, null, null),
                admitted,
                Set.of(RENAMED, SLOW, OF_ANOTHER),
                List.of(earlier),
                Map.of(
                        new ComposedFeedback.Anchor(SLOW_PROBLEM, 0),
                        new CommentAnchor("Page.java", 4, 4, CommentAnchor.Side.NEW)));

        if (refused == null) assertThatCode(build).doesNotThrowAnyException();
        else
            assertThatThrownBy(build)
                    .isInstanceOfSatisfying(
                            FeedbackTextRefusedException.class,
                            refusal -> assertThat(refusal.rule()).isEqualTo(refused));
    }

    /** A text can rest on a public and a private observation. On the work, the private one still supplies nothing. */
    @ParameterizedTest
    @CsvSource({"ON_WORK, false", "CONVERSATION, true"})
    void shouldTakeNoNumberFromAPrivateObservationThatATextOnTheWorkRestsOn(
            FeedbackDestination destination, boolean accepted) {
        boolean onWork = destination == FeedbackDestination.ON_WORK;
        var basis = List.of(RENAMED, SECRET);
        var piece = new ComposedFeedback(
                destination,
                basis,
                "The new name is in 43 notes.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                onWork ? FeedbackCopyKind.SUMMARY : FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(
                                        new FeedbackCompositionTrace.Support(RENAMED, null),
                                        new FeedbackCompositionTrace.Support(SECRET, null)))),
                        List.of(),
                        null,
                        RENAMED),
                null);
        ThrowingCallable build = () -> FeedbackDraftBuilder.build(
                RuntimeReviewTestData.job(),
                new FeedbackPackage(basis, List.of(piece), onWork, null, null, null),
                List.of(
                        new AdmittedResultSnapshot(RENAMED, candidate("The new name is in 31 files."), List.of()),
                        new AdmittedResultSnapshot(SECRET, candidate("The new name is in 43 notes."), List.of())),
                Set.of(RENAMED),
                List.of(),
                Map.of());

        if (accepted) assertThatCode(build).doesNotThrowAnyException();
        else
            assertThatThrownBy(build)
                    .isInstanceOfSatisfying(
                            FeedbackTextRefusedException.class,
                            refusal -> assertThat(refusal.rule()).isEqualTo("COUNT"));
    }

    /** The server refuses the package before a number of one developer could stand beside another's. */
    @Test
    void shouldRefuseOneTextAboutTwoDevelopers() {
        var piece = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(RENAMED, OF_ANOTHER),
                "One change has 31 files and the other has 77 tests.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(
                                        new FeedbackCompositionTrace.Support(RENAMED, null),
                                        new FeedbackCompositionTrace.Support(OF_ANOTHER, null)))),
                        List.of(),
                        null,
                        RENAMED),
                null);

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(piece.resultIds(), List.of(piece), false, null, null, null),
                        List.of(
                                new AdmittedResultSnapshot(
                                        RENAMED, candidate("The new name is in 31 files."), List.of()),
                                new AdmittedResultSnapshot(
                                        OF_ANOTHER, candidate(6L, "The new name is in 77 tests."), List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOf(AdmissionConflictException.class);
    }

    private static ResultCandidate candidate(String explanation) {
        return candidate(5L, explanation);
    }

    private static ResultCandidate candidate(long developer, String explanation) {
        var candidate = mock(ResultCandidate.class);
        lenient().when(candidate.developerId()).thenReturn(developer);
        lenient().when(candidate.practiceId()).thenReturn(31L);
        lenient().when(candidate.summary()).thenReturn("The change is not finished");
        lenient().when(candidate.explanation()).thenReturn(explanation);
        lenient().when(candidate.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        return candidate;
    }

    private static ResultCandidate renamed() {
        var candidate = candidate("The new name is in 31 files, see https://names.example/ for the rule.");
        lenient().when(candidate.summary()).thenReturn("The rename left out 6 folders");
        return candidate;
    }

    private static ProblemCandidate slowProblem() {
        var problem = problem(null);
        lenient().when(problem.summary()).thenReturn("The slowest query reads 64 rows");
        lenient().when(problem.explanation()).thenReturn("The slowest query runs for 9 seconds.");
        return problem;
    }

    private static ProblemCandidate problem(@Nullable String nextStep) {
        var problem = mock(ProblemCandidate.class);
        lenient().when(problem.summary()).thenReturn("The change is not finished");
        lenient().when(problem.explanation()).thenReturn(NO_NUMBER);
        lenient().when(problem.nextStep()).thenReturn(nextStep);
        return problem;
    }
}
