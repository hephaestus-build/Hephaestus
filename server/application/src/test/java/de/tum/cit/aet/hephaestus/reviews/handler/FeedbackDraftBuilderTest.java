package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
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

class FeedbackDraftBuilderTest extends BaseUnitTest {
    @Test
    void shouldAllocateAStableSummaryCopyFromAnAdmittedBasis() {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID();
        var candidate = candidate();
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
        var candidate = candidate();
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
        var candidate = candidate();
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
                                        List.of(new AdmittedProblemSnapshot(problemId, mock(ProblemCandidate.class)))),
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
        var candidate = candidate();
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

    /** The model has only a few tries, so one correction names every refused card. */
    @Test
    void shouldNameEveryRefusedCardOfAPackage() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID(), third = UUID.randomUUID();
        var row = candidate();
        var cards = List.of(
                card(first, "Keep the cause", "Ask @octocat about it."),
                card(second, "Name the timeout", "See https://other.example.net/fix for the fix."),
                card(third, "Close the reader", "The reader stays open."));

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(List.of(first, second, third), cards, false, null, null, null),
                        List.of(
                                new AdmittedResultSnapshot(first, row, List.of()),
                                new AdmittedResultSnapshot(second, row, List.of()),
                                new AdmittedResultSnapshot(third, row, List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .hasMessage("A composed feedback text breaks the text policy: MENTION in page.body")
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.field()).isEqualTo("page.body");
                    assertThat(refused.correction())
                            .contains("Card \"Keep the cause\": The card's body has an @-mention")
                            .contains("Card \"Name the timeout\": The card's body has a link")
                            .doesNotContain("Close the reader");
                });
    }

    /** The title of a refused card names it to the model, except when the title itself repeats a token. */
    @Test
    void shouldNotRepeatACredentialInTheTitleOfARefusedCard() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        String token = "ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0";
        var row = candidate();
        var cards = List.of(
                card(first, "Revoke " + token, "The token is in the work."),
                card(second, "Name the timeout", "Ask @octocat about it."));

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
                            .contains("Card \"Name the timeout\": The card's body has an @-mention")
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

    @ParameterizedTest
    @EnumSource(
            value = FeedbackDestination.class,
            names = {"ON_WORK", "CONVERSATION"})
    void shouldBindOnlyPublicDraftsToTheRequestsContextRatherThanTheComposedTrace(FeedbackDestination destination) {
        var job = RuntimeReviewTestData.job();
        UUID resultId = UUID.randomUUID();
        var candidate = candidate();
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
        var candidate = candidate();
        when(candidate.developerId()).thenReturn(5L);
        var admitted = List.of(new AdmittedResultSnapshot(
                resultId, candidate, List.of(new AdmittedProblemSnapshot(problemId, mock(ProblemCandidate.class)))));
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
        // The policy reads the text that is stored: without the white space at its start, and a title on one line.
        boolean oneLine = field.equals("title") || field.equals("nextStep");
        String mention = (oneLine ? "Keep the cause.\n\n" : "") + "    Ask @octocat about the cause.";
        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        job, request.apply(mention), admitted, Set.of(resultId), List.of(), anchors))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.destination()).isEqualTo(destination);
                    assertThat(refused.rule()).isEqualTo("MENTION");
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
        var silent = candidate();
        lenient().when(silent.developerId()).thenReturn(5L);
        lenient().when(silent.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        var citation = mock(EvidenceCitation.class);
        lenient().when(citation.quote()).thenReturn("See https://internal.example/run/7");
        var linking = candidate();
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

    private static final UUID SPOKEN = UUID.fromString("30000000-0000-4000-8000-000000000001");
    private static final UUID OF_ANOTHER = UUID.fromString("30000000-0000-4000-8000-000000000004");
    private static final UUID EARLIER = UUID.fromString("30000000-0000-4000-8000-000000000002");
    private static final UUID QUIET = UUID.fromString("30000000-0000-4000-8000-000000000003");

    @Test
    void shouldRefuseOneTextAboutTwoDevelopers() {
        var piece = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(SPOKEN, OF_ANOTHER),
                "One change has 31 files and the other has 77 tests.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(
                                        new FeedbackCompositionTrace.Support(SPOKEN, null),
                                        new FeedbackCompositionTrace.Support(OF_ANOTHER, null)))),
                        List.of(),
                        null,
                        SPOKEN),
                null);

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(piece.resultIds(), List.of(piece), false, null, null, null),
                        List.of(
                                new AdmittedResultSnapshot(SPOKEN, candidate(), List.of()),
                                new AdmittedResultSnapshot(OF_ANOTHER, candidate(6L), List.of())),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOf(AdmissionConflictException.class);
    }

    /** A card may cite earlier results, but only of the same developer and practice. No other text may cite one. */
    @ParameterizedTest
    @CsvSource({
        "PRACTICE_PAGE, 5, 31, true",
        "PRACTICE_PAGE, 6, 31, false",
        "PRACTICE_PAGE, 5, 32, false",
        "CONVERSATION, 5, 31, false",
    })
    void shouldCiteAnEarlierResultOnlyOnACardOfTheSameDeveloperAndPractice(
            FeedbackDestination destination, long developer, long practice, boolean accepted) {
        var earlier = mock(ResultHistoryEntry.class);
        lenient().when(earlier.resultId()).thenReturn(EARLIER);
        lenient().when(earlier.developerAccountId()).thenReturn(developer);
        lenient().when(earlier.practiceId()).thenReturn(practice);
        boolean onPage = destination == FeedbackDestination.PRACTICE_PAGE;
        var piece = new ComposedFeedback(
                destination,
                List.of(SPOKEN, EARLIER),
                onPage ? null : "The reader stays open again.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                onPage ? FeedbackCopyKind.SUMMARY : FeedbackCopyKind.CHAT_TURN,
                                0,
                                List.of(
                                        new FeedbackCompositionTrace.Support(SPOKEN, null),
                                        new FeedbackCompositionTrace.Support(EARLIER, null)))),
                        List.of(),
                        null,
                        SPOKEN),
                onPage ? new ComposedFeedback.Page("Close the reader", "The reader stays open.", "Close it.") : null);
        ThrowingCallable build = () -> FeedbackDraftBuilder.build(
                RuntimeReviewTestData.job(),
                new FeedbackPackage(piece.resultIds(), List.of(piece), false, null, null, null),
                List.of(new AdmittedResultSnapshot(SPOKEN, candidate(), List.of())),
                Set.of(),
                List.of(earlier),
                Map.of());

        if (accepted) assertThatCode(build).doesNotThrowAnyException();
        else assertThatThrownBy(build).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseALineNoteWhoseAnchorIsGone() {
        UUID problemId = UUID.randomUUID();
        var piece = new ComposedFeedback(
                FeedbackDestination.ON_WORK,
                List.of(SPOKEN),
                null,
                List.of(new ComposedFeedback.Note(problemId, 0, "Close the reader.")),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.LINE_NOTE,
                                0,
                                List.of(new FeedbackCompositionTrace.Support(SPOKEN, problemId)))),
                        List.of(),
                        null,
                        null),
                null);

        assertThatThrownBy(() -> FeedbackDraftBuilder.build(
                        RuntimeReviewTestData.job(),
                        new FeedbackPackage(List.of(SPOKEN), List.of(piece), true, null, null, null),
                        List.of(new AdmittedResultSnapshot(
                                SPOKEN,
                                candidate(),
                                List.of(new AdmittedProblemSnapshot(problemId, mock(ProblemCandidate.class))))),
                        Set.of(),
                        List.of(),
                        Map.of()))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseTwoReviewsOnTheSameWork() {
        assertThatThrownBy(() -> onWork(
                        new ComposedFeedback(
                                FeedbackDestination.ON_WORK,
                                List.of(SPOKEN),
                                "Close the reader.",
                                List.of(),
                                null,
                                summaryOf(SPOKEN),
                                null),
                        new ComposedFeedback(
                                FeedbackDestination.ON_WORK,
                                List.of(QUIET),
                                "Name the timeout.",
                                List.of(),
                                null,
                                summaryOf(QUIET),
                                null)))
                .isInstanceOf(AdmissionConflictException.class);
    }

    /** The basis follows the order of the results, not the order in which the composer closed them. */
    @Test
    void shouldKeepTheReasonAndTheBasisOfAReviewThatStaysQuiet() {
        var trace = new FeedbackCompositionTrace(
                List.of(),
                List.of(
                        new FeedbackCompositionTrace.QuietDecision(
                                List.of(new FeedbackCompositionTrace.Support(QUIET, null)), "BELOW_BAR", List.of()),
                        new FeedbackCompositionTrace.QuietDecision(
                                List.of(new FeedbackCompositionTrace.Support(SPOKEN, null)),
                                "ALREADY_SAID",
                                List.of("github:review-comment:7"))),
                null,
                null);

        var draft = onWork(quiet(trace)).getFirst();

        assertThat(draft.state()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(draft.stopReason()).isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD);
        assertThat(draft.copies()).isEmpty();
        assertThat(draft.basis()).extracting(FeedbackBasisInput::resultId).containsExactly(SPOKEN, QUIET);
    }

    @Test
    void shouldRefuseAQuietReviewThatStillNamesACopy() {
        var trace = new FeedbackCompositionTrace(
                summaryOf(SPOKEN).copies(),
                List.of(new FeedbackCompositionTrace.QuietDecision(
                        List.of(new FeedbackCompositionTrace.Support(QUIET, null)), "BELOW_BAR", List.of())),
                null,
                null);

        assertThatThrownBy(() -> onWork(quiet(trace))).isInstanceOf(AdmissionConflictException.class);
    }

    private static ComposedFeedback quiet(FeedbackCompositionTrace trace) {
        return new ComposedFeedback(
                FeedbackDestination.ON_WORK,
                List.of(SPOKEN, QUIET),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                trace,
                null);
    }

    private static FeedbackCompositionTrace summaryOf(UUID resultId) {
        return new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY, 0, List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                List.of(),
                null,
                null);
    }

    /** Builds a package for the work from two results of one developer. */
    private static List<FeedbackDraft> onWork(ComposedFeedback... pieces) {
        return FeedbackDraftBuilder.build(
                RuntimeReviewTestData.job(),
                new FeedbackPackage(List.of(SPOKEN, QUIET), List.of(pieces), true, null, null, null),
                List.of(
                        new AdmittedResultSnapshot(SPOKEN, candidate(), List.of()),
                        new AdmittedResultSnapshot(QUIET, candidate(), List.of())),
                Set.of(),
                List.of(),
                Map.of());
    }

    private static ResultCandidate candidate() {
        return candidate(5L);
    }

    private static ResultCandidate candidate(long developer) {
        var candidate = mock(ResultCandidate.class);
        lenient().when(candidate.developerId()).thenReturn(developer);
        lenient().when(candidate.practiceId()).thenReturn(31L);
        lenient().when(candidate.evidence()).thenReturn(new ResultEvidence(List.of(), null, null, List.of()));
        return candidate;
    }
}
