package de.tum.cit.aet.hephaestus.mentor.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.composer.JsonText;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions.Prompt;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** What the mentor's practice-page call offers, and which of its answers the check refuses. */
@Tag("unit")
class PracticePageCompositionsAdapterTest {
    private static final long ACCOUNT = 5L;
    private static final Instant AT = Instant.parse("2026-12-14T10:00:00Z");
    private static final String QUOTE = "return without the failure cause";

    private final JsonMapper mapper = new JsonMapper();
    private final SealedAdmissions admissions = mock(SealedAdmissions.class);
    private final SealedReviewReads sealed = mock(SealedReviewReads.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final FeedbackCompositionService composition = mock(FeedbackCompositionService.class);
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final FeedbackHistoryQuery history = mock(FeedbackHistoryQuery.class);
    private final TransactionTemplate transactions = new TransactionTemplate() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };
    private final PracticePageCompositionsAdapter adapter = new PracticePageCompositionsAdapter(
            admissions, sealed, routes, receipts, composition, projection, history, transactions, mapper);
    private final SealedReviewRef review = review();

    @BeforeEach
    void readsRun() {
        when(receipts.indexLateRead(any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(receipts.captureAttempt(any(), anyLong(), anyInt())).thenReturn(Optional.of(0));
        when(admissions.databaseClock()).thenReturn(AT);
        when(sealed.onlyAbout(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(true);
        when(projection.answeredProblems(anyLong(), any(), any(), any())).thenReturn(Set.of());
    }

    /** A review can find more unmet practices than one package of feedback holds. Each gets its own decision. */
    @Test
    void shouldDecideEveryUnmetPracticeWhenOnePackageCannotHoldThem() {
        int unmet = OnWorkFeedback.MAX_DRAFTS + 1;
        var rows = results(unmet);
        support(List.of());
        Prompt prompt = open();
        assertThat(mapper.readTree(prompt.toolParameters()).at("/properties/cards/items/properties/practiceSlug/enum"))
                .hasSize(unmet);
        var answer = mapper.createObjectNode();
        var cards = answer.putArray("cards");
        for (int practice = 1; practice <= unmet; practice++)
            cards.addObject()
                    .put("practiceSlug", "practice-" + practice)
                    .put("action", "WITHHOLD")
                    .putArray("basedOn")
                    .add(rows.get(practice - 1).id().toString());

        assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), answer.toString()))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Checked.class,
                        checked -> assertThat(checked.drafts())
                                .hasSize(unmet)
                                .allSatisfy(draft -> assertThat(draft.stopReason())
                                        .isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD)));
    }

    /** A card describes a pattern, so no part of it repeats the words of the current work. */
    @ParameterizedTest
    @ValueSource(strings = {"title", "body", "nextStep"})
    void shouldRefuseACardThatCopiesAQuoteInAnyPart(String part) {
        assertThat(answerWith(Map.of(part, "You " + QUOTE + ".")))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.errors())
                                .anySatisfy(error -> assertThat(error).contains("do not copy a quote")));
    }

    /** A longer card is refused with the limit, so the model can shorten it. */
    @Test
    void shouldRefuseACardWhoseBodyOrNextStepIsLongerThanItsLimit() {
        assertThat(answerWith(Map.of(
                        "body", "a".repeat(PracticePageCompositionsAdapter.BODY),
                        "nextStep", "b".repeat(PracticePageCompositionsAdapter.NEXT_STEP))))
                .isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
        for (var tooLong : List.of(
                Map.of("body", "a".repeat(PracticePageCompositionsAdapter.BODY + 1)),
                Map.of("nextStep", "b".repeat(PracticePageCompositionsAdapter.NEXT_STEP + 1))))
            assertThat(answerWith(tooLong))
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Check.Refused.class,
                            refused -> assertThat(refused.errors())
                                    .anySatisfy(error -> assertThat(error)
                                            .contains("at most " + PracticePageCompositionsAdapter.BODY)));
    }

    /** The page shows "Try next:" between the body and the next step, so words that run across them copy nothing. */
    @Test
    void shouldAcceptACardWhoseBodyAndNextStepOnlyTogetherMatchAQuote() {
        int space = QUOTE.lastIndexOf(' ');
        assertThat(answerWith(
                        Map.of("body", "You " + QUOTE.substring(0, space), "nextStep", QUOTE.substring(space + 1))))
                .isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
    }

    /**
     * The person answered one of a result's two problems before the session. The model reads the open one only: not the
     * answered one, and not the result's own words, which can repeat it. The check reads the same cutoff.
     */
    @Test
    void shouldLeaveAnAnsweredProblemAndItsResultsWordsOutOfThePrompt() {
        var row = withProblems(results(1).getFirst(), "The answered point", "The open point");
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(List.of(row));
        when(projection.answeredProblems(anyLong(), any(), any(), any()))
                .thenReturn(Set.of(row.problems().getFirst().id()));
        support(List.of());

        Prompt prompt = open();

        assertThat(prompt.answerCutoff()).isEqualTo(AT);
        assertThat(prompt.input())
                .contains("The open point")
                .doesNotContain(
                        "The answered point",
                        row.candidate().summary(),
                        row.candidate().explanation());
        assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), withhold("practice-1", row)))
                .isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
        verify(composition).readForPreparation(anyLong(), any(), any(), eq(Set.of()), eq(prompt.answerCutoff()));
    }

    /**
     * A practice whose every point the person answered, and one that the page's support closed, have nothing new to
     * say. The model is not asked about them, and each is stored as withheld with that reason beside the decided one.
     */
    @Test
    void shouldWithholdAPracticeWithNothingNewWithoutAskingTheModel() {
        var rows = results(3);
        var answered = withProblems(rows.get(0), "The answered point");
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT))
                .thenReturn(List.of(answered, rows.get(1), rows.get(2)));
        when(projection.answeredProblems(anyLong(), any(), any(), any()))
                .thenReturn(Set.of(answered.problems().getFirst().id()));
        reads(
                page(List.of()),
                null,
                Map.of(FeedbackDestination.PRACTICE_PAGE, List.of(rows.get(1).id())));

        Prompt prompt = open();

        assertThat(mapper.readTree(prompt.toolParameters())
                        .at("/properties/cards/items/properties/practiceSlug/enum")
                        .toString())
                .isEqualTo("[\"practice-3\"]");
        assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), withhold("practice-3", rows.get(2))))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Checked.class,
                        checked -> assertThat(checked.drafts())
                                .allSatisfy(draft -> assertThat(draft.state()).isEqualTo(FeedbackState.WITHHELD))
                                .extracting(FeedbackDraft::stopReason)
                                .containsExactlyInAnyOrder(
                                        FeedbackStopReason.COMPOSER_WITHHELD,
                                        FeedbackStopReason.NOTHING_NEW,
                                        FeedbackStopReason.NOTHING_NEW));
    }

    /**
     * A review with a result about somebody else gave its author no private feedback before the mentor wrote it. So the
     * person's earlier results and feedback go to its model only when the person chose that kind of model.
     */
    @Test
    void shouldReadNothingOfThePersonWhenAReviewOfSeveralPeopleRunsOutsideTheirChoice() {
        results(1);
        support(List.of());
        when(sealed.onlyAbout(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(false);
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 11L, 12L, review.workspaceId());
        var route =
                new ModelRoute(review.workspaceId(), 13L, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, model);
        when(routes.routeForPeople(review.workspaceId(), RunModelUse.PRACTICE_REVIEW, List.of(ACCOUNT)))
                .thenReturn(Optional.of(route));

        assertThat(adapter.prompt(review, ACCOUNT)).isEmpty();
        verifyNoInteractions(composition);

        when(routes.allows(review.workspaceId(), ACCOUNT, model)).thenReturn(true);

        assertThat(adapter.prompt(review, ACCOUNT)).get().isInstanceOf(PracticePageCompositions.Session.Open.class);

        // The built prompt leaves only while the choice still allows the model: the person can narrow it in between.
        when(admissions.admittedAttempt(
                        review.jobId(), review.workspaceId(), review.reviewId(), review.admissionDigest()))
                .thenReturn(Optional.of(0));
        when(receipts.vouchesForLiveAttempt(any(), anyLong(), anyInt())).thenReturn(true);
        assertThat(adapter.maySend(review, ACCOUNT)).isTrue();
        when(routes.allows(review.workspaceId(), ACCOUNT, model)).thenReturn(false);
        assertThat(adapter.maySend(review, ACCOUNT)).isFalse();
        assertThat(adapter.vouches(review)).isTrue();
    }

    /**
     * Earlier words that a composition of today leaves out for their size are left out of the mentor's request too: first
     * the words, then the whole block.
     */
    @Test
    void shouldLeaveOutEarlierWordsThatAreTooManyForOneBlock() {
        results(1);
        reads(page(List.of()), new PrivateFeedbackHistory(AT, 30, false, 0, List.of(card("Kept words"))));
        assertThat(open().input()).contains("Kept words");

        reads(
                page(List.of()),
                new PrivateFeedbackHistory(
                        AT, 30, false, 0, List.of(card("Marked words"), card("x".repeat(JsonText.BLOCK_LIMIT)))));
        assertThat(mapper.readTree(open().input()).at("/privateHistory/delivered"))
                .hasSize(2);
        assertThat(open().input()).doesNotContain("Marked words");

        reads(
                page(List.of()),
                new PrivateFeedbackHistory(
                        AT,
                        200,
                        false,
                        0,
                        Stream.generate(() -> card("Marked words")).limit(200).toList()));
        assertThat(mapper.readTree(open().input()).path("privateHistory").isString())
                .isTrue();
    }

    /**
     * No note for a conversation is in the request. It still counts in the size, as in a composition of today, so notes
     * that fill the block take the words of a short card with them.
     */
    @Test
    void shouldCountTheNotesForAConversationInTheSizeButNotGiveThem() {
        results(1);
        reads(
                page(List.of()),
                new PrivateFeedbackHistory(AT, 30, false, 0, List.of(note("Private talk"), card("Kept words"))));
        assertThat(open().input()).contains("Kept words").doesNotContain("Private talk", "CONVERSATION");

        reads(
                page(List.of()),
                new PrivateFeedbackHistory(
                        AT, 30, false, 0, List.of(note("x".repeat(JsonText.BLOCK_LIMIT)), card("Marked words"))));
        assertThat(mapper.readTree(open().input()).at("/privateHistory/delivered"))
                .hasSize(1);
        assertThat(open().input()).doesNotContain("Marked words", "CONVERSATION");
    }

    /** When no unmet practice has anything new to say, there is no prompt, and the withheld drafts record why. */
    @Test
    void shouldStayQuietWhenNoPracticeHasAnythingNew() {
        var answered = withProblems(results(1).getFirst(), "The answered point");
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(List.of(answered));
        when(projection.answeredProblems(anyLong(), any(), any(), any()))
                .thenReturn(Set.of(answered.problems().getFirst().id()));
        support(List.of());

        assertThat(adapter.prompt(review, ACCOUNT).orElseThrow())
                .isInstanceOfSatisfying(
                        PracticePageCompositions.Session.Quiet.class,
                        quiet -> assertThat(quiet.drafts())
                                .singleElement()
                                .extracting(FeedbackDraft::stopReason)
                                .isEqualTo(FeedbackStopReason.NOTHING_NEW));
    }

    /**
     * An erasure freezes and deletes a person's results under the copy fence. The session and the check both read the
     * results only after they hold it, so no erasure can fit between the read and the answer that rests on it.
     */
    @Test
    void shouldReadTheResultsOnlyUnderTheCopyFence() {
        var row = results(1).getFirst();
        support(List.of());

        Prompt prompt = open();
        adapter.call(review, ACCOUNT, prompt, prompt.toolName(), withhold("practice-1", row));

        var order = inOrder(receipts, sealed);
        for (int read = 0; read < 2; read++) {
            order.verify(receipts).holdCopyAdmission();
            order.verify(sealed).forOwner(review.workspaceId(), review.reviewId(), ACCOUNT);
        }
        order.verifyNoMoreInteractions();
    }

    /**
     * A frozen assignment that is gone refuses the page's read as a refused text, a conflict or a lost copy does: the
     * page then records its own silence, and the claim does not repeat the paid work call.
     */
    @Test
    void shouldRefuseThePageReadWhenAFrozenAssignmentIsGone() {
        results(1);
        support(List.of());
        when(admissions.practiceSlugs(any())).thenThrow(new JobPreparationException("The assignment is gone"));

        assertThat(adapter.prompt(review, ACCOUNT)).isEmpty();
    }

    /** The check reads the assignments again, and a gone one refuses the answer instead of failing the call. */
    @Test
    void shouldRefuseTheCheckWhenAFrozenAssignmentIsGone() {
        var row = results(1).getFirst();
        support(List.of());
        Prompt prompt = open();
        when(admissions.practiceSlugs(any())).thenThrow(new JobPreparationException("The assignment is gone"));

        assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), withhold("practice-1", row)))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused ->
                                assertThat(refused.reason()).isEqualTo(WorkPlaceCompositions.CheckRefusal.PLACE_GONE));
    }

    /** No card can speak about work that only one item shows. The server then leaves a note, and no model writes it. */
    @Test
    void shouldLeaveOneNoteForTheConversationAboutAPracticeThatOneItemShows() {
        var rows = results(2);
        seenOnce(rows, ConversationDecision.ADMIT);

        assertThat(notes(rows)).singleElement().satisfies(note -> {
            assertThat(note.state()).isEqualTo(FeedbackState.READY);
            assertThat(note.developerId()).isEqualTo(ACCOUNT);
            assertThat(note.body())
                    .isEqualTo(PracticePagePieces.NOTE + "\n\n"
                            + rows.getFirst().candidate().summary());
            assertThat(note.basis())
                    .singleElement()
                    .extracting(FeedbackBasisInput::resultId)
                    .isEqualTo(rows.getFirst().id());
        });
    }

    /** A practice whose pattern the page admits belongs on the page, so it gets no note. */
    @Test
    void shouldLeaveNoNoteAboutAPracticeThatThePageCanSpeakAbout() {
        var rows = results(1);
        reads(
                page(List.of(occurrence(rows.getFirst().id(), "42"), occurrence(UUID.randomUUID(), "84"))),
                eligible(rows, ConversationDecision.ADMIT),
                Map.of());

        assertThat(notes(rows)).isEmpty();
    }

    /** The conversation's own rules decide who gets a note, as they do for a composed one. */
    @Test
    void shouldLeaveNoNoteThatTheConversationDoesNotAdmit() {
        var rows = results(1);
        seenOnce(rows, ConversationDecision.CONVERSATION_UNAVAILABLE);

        assertThat(notes(rows)).isEmpty();
    }

    /**
     * The first practice had a card or a raised note lately, so this review's note is about the second one. After a card,
     * one new piece of work is all that the practice's support holds. The time counts from when the person saw the
     * feedback, or from its preparation while a card is unread. A note that still waits holds nothing back.
     */
    @ParameterizedTest
    @CsvSource({
        "CONVERSATION, DELIVERED, 15, 2, true",
        "CONVERSATION, DELIVERED, 20, 15, false",
        "CONVERSATION, READY, 3, , false",
        "PRACTICE_PAGE, DELIVERED, 15, 2, true",
        "PRACTICE_PAGE, READY, 3, , true",
        "PRACTICE_PAGE, READY, 15, , false"
    })
    void shouldLeaveNoNoteAboutAPracticeThatHadPrivateFeedbackLately(
            FeedbackDestination destination,
            FeedbackState state,
            int preparedDaysAgo,
            @Nullable Integer seenDaysAgo,
            boolean lately) {
        var rows = results(2);
        seenOnce(rows, ConversationDecision.ADMIT);
        var raised = mock(FeedbackHistoryEntry.class);
        when(raised.destination()).thenReturn(destination);
        when(raised.state()).thenReturn(state);
        when(raised.createdAt()).thenReturn(AT.minus(Duration.ofDays(preparedDaysAgo)));
        when(raised.deliveredAt()).thenReturn(seenDaysAgo == null ? null : AT.minus(Duration.ofDays(seenDaysAgo)));
        when(raised.practiceSlugs()).thenReturn(List.of("practice-1"));
        when(history.privateForDeveloper(
                        eq(review.workspaceId()),
                        eq(ACCOUNT),
                        eq(AT.minus(PracticePageCompositionsAdapter.NOTE_PAUSE.multipliedBy(2))),
                        anyInt()))
                .thenReturn(List.of(raised));

        assertThat(notes(rows))
                .singleElement()
                .satisfies(note -> assertThat(note.basis())
                        .singleElement()
                        .extracting(FeedbackBasisInput::resultId)
                        .isEqualTo((lately ? rows.getLast() : rows.getFirst()).id()));
    }

    /** The words of a result can repeat a problem that the person answered, or break the text policy. The page stays. */
    @Test
    void shouldKeepThePageWhenTheWordsOfTheResultCannotBeANote() {
        var answered = withProblems(results(1).getFirst(), "The answered point", "The open point");
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(List.of(answered));
        when(projection.answeredProblems(anyLong(), any(), any(), any()))
                .thenReturn(Set.of(answered.problems().getFirst().id()));
        seenOnce(List.of(answered), ConversationDecision.ADMIT);
        assertThat(notes(List.of(answered))).isEmpty();

        when(projection.answeredProblems(anyLong(), any(), any(), any())).thenReturn(Set.of());
        var mention = withSummary(answered, "Ask @someone to look at it");
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(List.of(mention));
        assertThat(notes(List.of(mention))).isEmpty();
    }

    /** The conversation drafts beside an answer that withholds every card. The page's own drafts are always there. */
    private List<FeedbackDraft> notes(List<AdmittedResultSnapshot> rows) {
        Prompt prompt = open();
        var answer = mapper.createObjectNode();
        var cards = answer.putArray("cards");
        for (int practice = 1; practice <= rows.size(); practice++)
            cards.addObject()
                    .put("practiceSlug", "practice-" + practice)
                    .put("action", "WITHHOLD")
                    .putArray("basedOn")
                    .add(rows.get(practice - 1).id().toString());
        var drafts = assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), answer.toString()))
                .asInstanceOf(type(WorkPlaceCompositions.Check.Checked.class))
                .actual()
                .drafts();
        assertThat(drafts)
                .filteredOn(draft -> draft.destination() == FeedbackDestination.PRACTICE_PAGE)
                .hasSize(rows.size());
        return drafts.stream()
                .filter(draft -> draft.destination() == FeedbackDestination.CONVERSATION)
                .toList();
    }

    /** Only one item shows each practice of these results. */
    private void seenOnce(List<AdmittedResultSnapshot> rows, ConversationDecision conversation) {
        reads(
                new PracticePageSupport(
                        PracticePageSupport.State.COMPLETE,
                        AT,
                        rows.stream()
                                .map(row -> new PracticePageSupport.PracticeSupport(
                                        "practice-" + row.candidate().practiceId(),
                                        PracticePageDecision.UNCORROBORATED,
                                        FeedbackStopReason.UNCORROBORATED,
                                        List.of()))
                                .toList(),
                        null),
                eligible(rows, conversation),
                Map.of());
    }

    private static ConversationEligibility eligible(
            List<AdmittedResultSnapshot> rows, ConversationDecision conversation) {
        return new ConversationEligibility(
                ConversationEligibility.State.COMPLETE,
                AT,
                rows.stream()
                        .map(row -> new ConversationEligibility.ResultDecision(
                                row.id(),
                                conversation,
                                conversation == ConversationDecision.ADMIT
                                        ? null
                                        : FeedbackStopReason.RECIPIENT_UNAVAILABLE))
                        .toList());
    }

    private static AdmittedResultSnapshot withSummary(AdmittedResultSnapshot row, String summary) {
        var found = row.candidate();
        return new AdmittedResultSnapshot(
                row.id(),
                new ResultCandidate(
                        found.practiceId(),
                        found.practiceVersionId(),
                        found.itemId(),
                        found.itemVersion(),
                        found.developerId(),
                        found.outcome(),
                        summary,
                        found.explanation(),
                        found.evidence(),
                        found.example(),
                        found.coverage(),
                        found.problems()),
                row.problems());
    }

    private String withhold(String slug, AdmittedResultSnapshot row) {
        var answer = mapper.createObjectNode();
        answer.putArray("cards")
                .addObject()
                .put("practiceSlug", slug)
                .put("action", "WITHHOLD")
                .putArray("basedOn")
                .add(row.id().toString());
        return answer.toString();
    }

    private static AdmittedResultSnapshot withProblems(AdmittedResultSnapshot row, String... summaries) {
        return new AdmittedResultSnapshot(
                row.id(),
                row.candidate(),
                IntStream.range(0, summaries.length)
                        .mapToObj(position -> new AdmittedProblemSnapshot(
                                UUID.randomUUID(),
                                new ProblemCandidate(
                                        position,
                                        "point-" + position,
                                        Severity.MAJOR,
                                        summaries[position],
                                        summaries[position] + ", explained.",
                                        row.candidate().evidence().citations(),
                                        new StateBasis("The work shows it."),
                                        null)))
                        .toList());
    }

    /** What the check says of one new card about a pattern, with {@code parts} in place of its own words. */
    private WorkPlaceCompositions.Check answerWith(Map<String, String> parts) {
        var row = results(1).getFirst();
        support(List.of(occurrence(row.id(), "42"), occurrence(UUID.randomUUID(), "84")));
        Prompt prompt = open();
        var answer = mapper.createObjectNode();
        var card = answer.putArray("cards")
                .addObject()
                .put("practiceSlug", "practice-1")
                .put("action", "NEW")
                .put("title", "A pattern")
                .put("body", "A pattern across your work.")
                .put("nextStep", "Try one thing next time.");
        card.putArray("basedOn").add(row.id().toString());
        parts.forEach(card::put);
        return adapter.call(review, ACCOUNT, prompt, prompt.toolName(), answer.toString());
    }

    private Prompt open() {
        return assertThat(adapter.prompt(review, ACCOUNT).orElseThrow())
                .asInstanceOf(type(PracticePageCompositions.Session.Open.class))
                .actual()
                .prompt();
    }

    private SealedReviewRef review() {
        var job = RuntimeReviewTestData.job();
        when(admissions.find(job.getId(), job.getWorkspaceId(), job.getReviewId(), "admission"))
                .thenReturn(Optional.of(new SealedAdmissions.Sealed(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        UUID.randomUUID(),
                        0,
                        job.getInput(),
                        null)));
        return new SealedReviewRef(job.getWorkspaceId(), job.getReviewId(), job.getId(), "admission");
    }

    /** {@code count} practices, {@code practice-1} first, each with one result that did not meet it. */
    private List<AdmittedResultSnapshot> results(int count) {
        when(admissions.practiceSlugs(any()))
                .thenReturn(IntStream.rangeClosed(1, count)
                        .boxed()
                        .collect(Collectors.toMap(Integer::longValue, practice -> "practice-" + practice)));
        var rows = IntStream.rangeClosed(1, count)
                .mapToObj(PracticePageCompositionsAdapterTest::notMet)
                .toList();
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(rows);
        return rows;
    }

    private void support(List<PracticePageSupport.Occurrence> occurrences) {
        reads(page(occurrences), null, Map.of());
    }

    private static PracticePageSupport page(List<PracticePageSupport.Occurrence> occurrences) {
        return new PracticePageSupport(
                PracticePageSupport.State.COMPLETE,
                AT,
                occurrences.isEmpty()
                        ? List.of()
                        : List.of(new PracticePageSupport.PracticeSupport(
                                "practice-1", PracticePageDecision.ADMIT, null, occurrences)),
                null);
    }

    private void reads(PracticePageSupport page, PrivateFeedbackHistory said) {
        reads(new FeedbackCompositionContext(page, null, Map.of()), said);
    }

    private void reads(
            PracticePageSupport page,
            @Nullable ConversationEligibility conversation,
            Map<FeedbackDestination, List<UUID>> nothingNew) {
        reads(new FeedbackCompositionContext(page, conversation, nothingNew), null);
    }

    private void reads(FeedbackCompositionContext context, @Nullable PrivateFeedbackHistory said) {
        var read = new FeedbackCompositionService.Read(context, List.of(), List.of(), said, Map.of(), null, AT);
        when(composition.readForPracticePage(anyLong(), any(), any(), any(), any()))
                .thenReturn(read);
        when(composition.readForPreparation(anyLong(), any(), any(), any(), any()))
                .thenReturn(read);
    }

    /** One earlier card on the page with these words. */
    private static PrivateFeedbackHistory.Entry card(String body) {
        return said(FeedbackDestination.PRACTICE_PAGE, body);
    }

    private static PrivateFeedbackHistory.Entry note(String body) {
        return said(FeedbackDestination.CONVERSATION, body);
    }

    private static PrivateFeedbackHistory.Entry said(FeedbackDestination destination, String body) {
        var row = mock(FeedbackHistoryEntry.class);
        when(row.feedbackId()).thenReturn(UUID.randomUUID());
        when(row.destination()).thenReturn(destination);
        when(row.deliveredAt()).thenReturn(AT);
        when(row.body()).thenReturn(body);
        return new PrivateFeedbackHistory.Entry(row, List.of(), Currentness.CURRENT, false, null);
    }

    private static PracticePageSupport.Occurrence occurrence(UUID result, String item) {
        return new PracticePageSupport.Occurrence(
                result,
                "scm.pull_request",
                item,
                ResultOutcome.NOT_MET,
                ReviewOrigin.EVENT,
                "The cause is dropped",
                null,
                null,
                null,
                AT);
    }

    private static AdmittedResultSnapshot notMet(int practice) {
        return new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        practice,
                        21,
                        42,
                        "v1",
                        ACCOUNT,
                        ResultOutcome.NOT_MET,
                        "The cause is dropped",
                        "The handler catches the failure.",
                        new ResultEvidence(
                                List.of(new EvidenceCitation(
                                        new SourceKind("scm.pull-request.core"),
                                        "record",
                                        "record",
                                        null,
                                        null,
                                        3,
                                        3,
                                        QUOTE,
                                        null,
                                        null)),
                                null,
                                null,
                                List.of()),
                        null,
                        new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                        List.of()),
                List.of());
    }
}
