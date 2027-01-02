package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.contract.UnansweredMessages;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlaceNews;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook.Answer;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook.Look;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class WorkCallbacksTest {
    private static final Binding SESSION = new Binding(11, "session:shared:42", 0, 1, "OPERATIONAL");

    private final JsonMapper json = new JsonMapper();
    private final Members members = mock(Members.class);
    private final AnotherLook reviews = mock(AnotherLook.class);
    private final OpenQuestions questions = mock(OpenQuestions.class);
    private final SessionModel models = mock(SessionModel.class);
    private final BoardFeedbackDesk boards = mock(BoardFeedbackDesk.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final OnWork work = mock(OnWork.class);
    private final ObservedItems items = mock(ObservedItems.class);
    private final PlacePeople people = mock(PlacePeople.class);
    private final SessionDeliveries deliveries = mock(SessionDeliveries.class);
    private final UnansweredMessages unanswered = mock(UnansweredMessages.class);
    private final QuestionMeters meters = mock(QuestionMeters.class);
    private final WorkCallbacks callbacks = new WorkCallbacks(
            members,
            workspaces,
            Clock.systemUTC(),
            models,
            mock(SessionCalls.class),
            reviews,
            questions,
            boards,
            work,
            deliveries,
            items,
            people,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            unanswered,
            meters);

    private final BooleanSupplier stands = mock(BooleanSupplier.class);

    private JsonNode review(String item, String more) {
        return callbacks.invoke(SESSION, "review", json.readTree("""
                {"key":"call","item":"%s","question":"Is the retry safe?",%s}
                """.formatted(item, more)));
    }

    private static Look look(@Nullable String revision, String root) {
        return new Look(
                11,
                42,
                "shared:42",
                "call",
                revision == null ? null : new AnotherLook.Revision.Reviewed(new ItemVersion(revision, null)),
                "Is the retry safe?",
                root);
    }

    @BeforeEach
    void serve() {
        when(questions.begin(11, "shared:42", "call")).thenReturn(stands);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(EnumSet.allOf(DataHandlingTier.class)));
    }

    @Test
    void shouldNameTheReviewByTheFirstCauseOfTheTurn() {
        var review = UUID.randomUUID();
        when(reviews.request(look("r1", "message-1"), stands)).thenReturn(new Answer.Asked(review));
        when(reviews.request(look(null, "event-1"), stands)).thenReturn(new Answer.Refused("Not now."));

        assertThat(review(
                        "42",
                        "\"revision\":\"r1\",\"cause\":{\"source\":\"person\",\"id\":\"7\",\"root\":\"message-1\"}"))
                .isEqualTo(json.readTree("{\"review\":\"" + review + "\"}"));
        assertThat(review("42", "\"cause\":{\"source\":\"event\",\"id\":\"event-1\"}"))
                .isEqualTo(json.readTree("{\"refused\":\"Not now.\"}"));
    }

    /** A channel holds many items. A question there reads, writes and pays for its own item, and for no item elsewhere. */
    @Test
    void shouldLetThePlaceActOnlyForItsItems() {
        var channel = new Binding(11, "session:shared:11/3/T1/C1", 0, 1, "OPERATIONAL");
        when(items.place(11, 42)).thenReturn("11/3/T1/C1");
        when(items.place(11, 43)).thenReturn("11/3/T1/C2");
        var at = Instant.parse("2026-04-04T12:00:00Z");
        var nameless = new PersonIdentity(3, "lee", null);
        var root = new PlaceNews.Line("Mia", null, at, "The release is today.");
        var last = new PlaceNews.Line(null, nameless, at, "It is out.");
        when(people.subjects(11, "shared:11/3/T1/C1", Set.of(nameless))).thenReturn(Map.of(nameless, "tool:9"));
        when(work.news(11, 42, "t", "m", Optional.of("before")))
                .thenReturn(Optional.of(new PlaceNews(
                        List.of(),
                        List.of(root),
                        List.of(new PlaceNews.Other("t2", "44", 1, root, last)),
                        "after",
                        new LinkedHashSet<>(List.of("42", "44")),
                        false,
                        true,
                        List.of(
                                new PlaceNews.Heard(new Told("44", "m2", "digest", 240), nameless),
                                new PlaceNews.Heard(new Told("42", "m1", "other", null), null)))));
        Function<String, JsonNode> ask = item -> callbacks.invoke(channel, "news", json.readTree("""
                {%s"thread":"t","message":"m","since":"before"}
                """.formatted(item)));

        assertThat(ask.apply("\"item\":\"42\",")).isEqualTo(json.readTree("""
                {"state":"read","read":"after","more":false,"fromTop":true,"items":["42","44"],"here":[],
                 "top":[{"by":"Mia","at":"2026-04-04T12:00:00Z","text":"The release is today."}],
                 "others":[{"thread":"t2","item":"44","messages":1,
                            "first":{"by":"Mia","at":"2026-04-04T12:00:00Z","text":"The release is today."},
                            "last":{"who":"tool:9","at":"2026-04-04T12:00:00Z","text":"It is out."}}],
                 "told":[{"item":"44","id":"m2","words":"digest","size":240,"who":"tool:9"},{"item":"42","id":"m1","words":"other"}]}
                """));
        assertThatThrownBy(() -> ask.apply("\"item\":\"43\",")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> ask.apply("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> callbacks.invoke(
                        SESSION, "news", json.readTree("{\"item\":\"43\",\"thread\":\"t\",\"message\":\"m\"}")))
                .isInstanceOf(SecurityException.class);

        clearInvocations(members);
        callbacks.pay(channel, "reserve", _ -> json.createObjectNode());
        verify(members)
                .mayServeHeld(argThat(
                        w -> w.audience().equals(new Members.Nobody()) && w.use() == ServingUse.STARTED_REVIEW));
    }

    /** The words of a board are the words of the person who asked, so that person's choice of a model applies. */
    @Test
    void shouldServeTheSessionOfABoardForThePersonWhoAskedForItsReview() {
        when(boards.requester(11, 42)).thenReturn(Optional.of(new BoardReviewRequesters.Requester(9L, true)));

        callbacks.pay(SESSION, "reserve", _ -> json.createObjectNode());

        verify(members)
                .mayServeHeld(argThat(work ->
                        work.audience().equals(new Members.Board(9)) && work.use() == ServingUse.STARTED_REVIEW));
        verify(models).route(11, RunModelUse.PRACTICE_REVIEW, 9L, EnumSet.allOf(DataHandlingTier.class));
    }

    @ParameterizedTest
    @CsvSource(
            value = {"NULL, false", "9, false"},
            nullValues = "NULL")
    void shouldServeNoBoardWhosePersonIsGone(@Nullable Long account, boolean current) {
        when(boards.requester(11, 42)).thenReturn(Optional.of(new BoardReviewRequesters.Requester(account, current)));

        assertThatThrownBy(() -> callbacks.pay(SESSION, "reserve", _ -> json.createObjectNode()))
                .isInstanceOf(SecurityException.class);
        verifyNoInteractions(models);
    }

    @Test
    void shouldAnswerForAPausedWorkspaceAndFailOnlyWhileARightChanges() {
        Function<ModelRoute, JsonNode> unpaid = route -> {
            throw new AssertionError("no payment");
        };
        for (var paused : List.of(WaitReason.PAUSED, WaitReason.CLOSING)) {
            when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Wait(paused));
            assertThatThrownBy(() -> callbacks.pay(SESSION, "reserve", unpaid))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("workspacePaused");
        }
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Wait(WaitReason.BUSY));
        assertThatThrownBy(() -> callbacks.pay(SESSION, "reserve", unpaid))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void shouldAskForNoItemButItsOwnAndNotNameAPersonAsTheCause() {
        assertThatThrownBy(() -> review("43", "\"cause\":{\"source\":\"event\",\"id\":\"event-1\"}"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> review("42", "\"cause\":{\"source\":\"person\",\"id\":\"7\"}"))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldLetTheSessionDecideAboutARefusedRequestAlsoWithoutReviewsAndModel() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));
        when(workspaces.holdActive(11)).thenReturn(true);
        when(work.asked(11, 42)).thenReturn(new OnWork.Asked(List.of(new OnWork.Request("asked:GITHUB:44", true)), 5L));

        assertThat(callbacks.invoke(SESSION, "asked", json.readTree("{}")).toString())
                .isEqualTo("{\"requests\":[{\"id\":\"asked:GITHUB:44\",\"offered\":true}],\"read\":5}");
        callbacks.invoke(SESSION, "answer", json.readTree("{\"id\":\"asked:GITHUB:44\",\"say\":true}"));

        verify(work).answer(11, 42, "asked:GITHUB:44", true);
    }

    @Test
    void shouldDecideNothingWhileTheWorkspaceIsNotActive() {
        assertThat(callbacks.invoke(SESSION, "asked", json.readTree("{}")))
                .isEqualTo(json.readTree("{\"requests\":[]}"));
        assertThatThrownBy(() ->
                        callbacks.invoke(SESSION, "answer", json.readTree("{\"id\":\"asked:GITHUB:44\",\"say\":true}")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(work);
    }

    /** The session repeats the call until the server answers. */
    @Test
    void shouldCountTheEndOfAQuestionOnceAndRecordThatItsToolWasAway() {
        when(workspaces.holdActive(11)).thenReturn(true);
        var unread = UUID.randomUUID();
        when(deliveries.eventOf(11, 42, unread)).thenReturn(Optional.of(7L));
        when(deliveries.decided(eq(11L), eq(42L), eq(unread), any())).thenReturn(true, false);
        for (boolean first : List.of(true, false))
            assertThat(decided(unread, "\"unread\"")).isEqualTo(json.readTree("{\"recorded\":" + first + "}"));
        verify(unanswered, atLeastOnce()).record(11, 7, Unanswered.TOOL_UNREACHABLE);
        verify(meters).ended(QuestionMeters.Outcome.UNREAD, null);

        var refused = UUID.randomUUID();
        when(deliveries.decided(eq(11L), eq(42L), eq(refused), any())).thenReturn(true);
        decided(refused, "\"refused\",\"reason\":\"notAllowed\"");
        verify(meters).ended(QuestionMeters.Outcome.REFUSED, "notAllowed");
        verifyNoMoreInteractions(meters, unanswered);
    }

    /** The refusal to serve is often why the question ended. It must not keep the question open. */
    @Test
    void shouldRecordTheEndOfAQuestionThatNobodyMayAnswerAnyMore() {
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.SWITCHED_OFF));
        when(boards.requester(11, 42)).thenReturn(Optional.of(new BoardReviewRequesters.Requester(9L, false)));
        var question = UUID.randomUUID();
        when(deliveries.decided(eq(11L), eq(42L), eq(question), any())).thenReturn(true);
        assertThat(decided(question, "\"withdrawn\"")).isEqualTo(json.readTree("{\"recorded\":true}"));
        verify(meters).ended(QuestionMeters.Outcome.WITHDRAWN, null);
    }

    private JsonNode decided(UUID question, String outcome) {
        return callbacks.invoke(
                SESSION, "decided", json.readTree("{\"id\":\"" + question + "\",\"outcome\":" + outcome + "}"));
    }

    @Test
    void aRestartReadsTheOperationKeyWithoutIssuingAnotherSend() {
        var request = json.readTree("{\"key\":\"turn-7/action-2\"}");
        assertThat(callbacks.invoke(SESSION, "receipt", request).path("state").asString())
                .isEqualTo("missing");
        for (var state : Intent.State.values()) {
            var sent = mock(Intent.class);
            when(sent.state()).thenReturn(state);
            if (state == Intent.State.CONFIRMED) when(sent.receipt()).thenReturn("issue:123");
            when(work.receipt(11, 42, "turn-7/action-2")).thenReturn(Optional.of(sent));
            var answer = callbacks.invoke(SESSION, "receipt", request);
            assertThat(answer.path("state").asString())
                    .isEqualTo(
                            switch (state) {
                                case CONFIRMED -> "confirmed";
                                case SAVED, ATTEMPTING -> "pending";
                                case NOT_ATTEMPTED, FAILED -> "stopped";
                                case UNCERTAIN -> "unconfirmed";
                            });
            assertThat(answer.has("nativeId")).isEqualTo(state == Intent.State.CONFIRMED);
        }
    }
}
