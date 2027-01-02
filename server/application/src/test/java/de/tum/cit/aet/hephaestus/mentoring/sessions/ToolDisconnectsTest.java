package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkForgotten;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionMessageRemoved;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWords;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.DeleteAgain;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetMessage;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ToolDisconnectsTest {
    private static final JsonNode TAKEN = new JsonMapper().readTree("{\"ok\":true,\"value\":{\"position\":1}}");
    private final Instant at = Instant.parse("2026-01-02T00:00:00Z");
    private final JsonMapper json = new JsonMapper();
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final List<Object> events = new ArrayList<>();
    private final OwnerScope owners = mock(OwnerScope.class);
    private final ExportSources exports = mock(ExportSources.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final SessionWords words = mock(SessionWords.class);
    private final AnotherLook reviews = mock(AnotherLook.class);
    private final RecurringFeedbackTexts recurring = mock(RecurringFeedbackTexts.class);
    private final PersonalSessionAbsorption absorption = mock(PersonalSessionAbsorption.class);
    private final PersonalMessagePlaces places = mock(PersonalMessagePlaces.class);
    private final CopyEnds copies = new CopyEnds(
            new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)),
            sessions,
            owners,
            exports,
            new TransactionTemplate(transactions),
            Clock.fixed(at, ZoneOffset.UTC));
    private final ToolDisconnects disconnects = new ToolDisconnects(
            new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)),
            sessions,
            owners,
            exports,
            new TransactionTemplate(transactions),
            events::add,
            Clock.fixed(at, ZoneOffset.UTC),
            copies,
            places,
            words,
            reviews,
            recurring,
            absorption);
    private final MarkedSessions marks = new MarkedSessions(sessions);

    private ForgetTool stored() {
        disconnects.forgetTool(11, 5, "T");
        assertThat(events).hasSize(1);
        return (ForgetTool) events.getFirst();
    }

    @Test
    void shouldReachAMentorThatTakesInAHistoryMeanwhile() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        // The claim moves the history of 8 to 7 after the first read. Hephaestus of 8 is erased then.
        when(sessions.findPersonalSessions(11))
                .thenReturn(List.of("personal:11/8"))
                .thenReturn(List.of("personal:11/7"));
        var asked = new ArrayList<String>();
        var bodies = new ArrayList<JsonNode>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    asked.add(call.getArgument(2));
                    bodies.add(call.getArgument(5));
                    return json.readTree(
                            asked.size() == 1
                                    ? "{\"ok\":false,\"reason\":\"gone\"}"
                                    : "{\"ok\":true,\"value\":{\"position\":1}}");
                });
        var event = stored();
        // Hephaestus of 7 could have been told before the history came, so the event stays open for one more run.
        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
        assertThat(asked).containsExactly("session:personal:11/8", "session:personal:11/7");
        disconnects.forget(event);
        assertThat(asked).hasSize(3).last().isEqualTo("session:personal:11/7");
        assertThat(bodies.getLast().required("to").asString()).isEqualTo("personal:11/7");
        assertThat(bodies.getLast().required("at").asString()).isEqualTo(at.toString());
        assertThat(bodies.getLast().required("body"))
                .isEqualTo(json.createObjectNode()
                        .put("kind", "forget")
                        .put(
                                "connection",
                                PersonalMessagePlaces.conversation(11, "T").toString()));
    }

    /** Hephaestus of 7 is told, and then the history of 8 moves to it. The row of 8 is gone when its turn comes. */
    @Test
    void shouldTellAMentorAgainThatTookInAHistoryAfterItWasTold() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11))
                .thenReturn(List.of("personal:11/7", "personal:11/8"))
                .thenReturn(List.of("personal:11/7"));
        when(sessions.findByWorkspaceIdAndAddress(11, "personal:11/8")).thenReturn(Optional.empty());
        var asked = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    asked.add(call.getArgument(2));
                    return TAKEN;
                });
        var event = new PersonWorkErased(UUID.randomUUID(), 11, Instant.EPOCH, Set.of("4"));

        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
        disconnects.forget(event);

        assertThat(asked).containsExactly("session:personal:11/7", "session:personal:11/7");
    }

    @Test
    void shouldNotTellAMentorWhileAHistoryIsOnItsWayToIt() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7", "shared:4"));
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(absorption)
                .check(11, 7);
        var asked = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    asked.add(call.getArgument(2));
                    return TAKEN;
                });

        assertThatThrownBy(() ->
                        disconnects.forget(new PersonWorkErased(UUID.randomUUID(), 11, Instant.EPOCH, Set.of("4"))))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(asked).containsExactly("session:shared:4");
    }

    @Test
    void shouldTellEachSessionTheTimeOfTheLooksAgainAfterARestore() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7", "shared:4"));
        var told = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    told.add(call.getArgument(2) + " "
                            + call.<JsonNode>getArgument(5).required("body"));
                    return TAKEN;
                });
        var from = Instant.parse("2026-01-01T00:00:00Z");
        var to = disconnects.forgetLooks(11, from, Map.of());
        assertThat(to).isAfter(at);
        disconnects.forgetLooks(11, from, to, Map.of());
        events.forEach(event -> disconnects.forget((ForgetLooks) event));
        String body = " {\"kind\":\"uncopy\",\"from\":\"" + from + "\",\"to\":\"" + to + "\"}";
        assertThat(told).hasSize(4).containsOnly("session:personal:11/7" + body, "session:shared:4" + body);
    }

    @Test
    void shouldEraseTheWordsOnThePlansAndTheQuestionsBeforeAndAfterTheSessionsEndTheirs() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("shared:4"));
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenReturn(TAKEN);
        disconnects.forget(new PersonWorkErased(UUID.randomUUID(), 11, at, Set.of("4")));
        var order = inOrder(words, reviews, runtime);
        order.verify(words).forget(11);
        order.verify(reviews).eraseQuestions(11, at, copies.until());
        order.verify(runtime).post(eq("event"), eq(11L), any(), eq("system"), any(), any());
        order.verify(words).forget(11);
        order.verify(reviews).eraseQuestions(11, at, copies.until());
    }

    /** The session has not heard of the erasure yet, so it can still write from what it saw. */
    @Test
    void shouldDeleteRecurringFeedbackThatASessionSavesBeforeItIsTold() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var page = new ArrayList<>(List.of("before the erasure"));
        doAnswer(_ -> {
                    page.clear();
                    return null;
                })
                .when(recurring)
                .forget(11, Set.of("4"));
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7"));
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(_ -> {
                    assertThat(page).isEmpty();
                    page.add("before the session is told");
                    return TAKEN;
                });
        disconnects.forget(new PersonWorkErased(UUID.randomUUID(), 11, at, Set.of("4")));
        assertThat(page).isEmpty();
    }

    @Test
    void shouldEndTheExportsOfThePersonWhoseMessageIsGone() {
        disconnects.forget(new SessionMessageRemoved(UUID.randomUUID(), 11, "shared:4", "main", "reply:3"));
        verifyNoInteractions(exports);
        disconnects.forget(new SessionMessageRemoved(UUID.randomUUID(), 11, "personal:11/7", "main", "reply:3"));
        verify(exports).changed(7);
    }

    @Test
    void shouldDeleteAgainAfterARestoreOnlyInTheMentorOfThePerson() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findPersonalSessions(11)).thenReturn(List.of("personal:11/7", "personal:11/8"));
        var told = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    JsonNode envelope = call.getArgument(5);
                    told.add(call.getArgument(2) + " " + envelope.required("at").asString() + " "
                            + envelope.required("body"));
                    return json.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                });
        var through = Instant.parse("2026-01-01T00:00:00Z");
        disconnects.deleteAgain(11, 7, "main", "m-1", through);
        disconnects.deleteAgain(11, 7, "main", null, through);
        events.forEach(event -> disconnects.forget((DeleteAgain) event));
        String to = "session:personal:11/7 " + through + " {\"kind\":\"deleted\",\"conversation\":\"main\"";
        assertThat(told).containsExactly(to + ",\"message\":\"m-1\"}", to + "}");
    }

    @Test
    void shouldPublishADeletionOfARestoreBeforeItsOwnCommitAndEndTheExport() {
        var published = new ArrayList<Integer>();
        doAnswer(commit -> {
                    published.add(events.size());
                    return null;
                })
                .when(transactions)
                .commit(any());
        disconnects.deleteAgain(11, 7, "main", null, at);
        assertThat(published).containsExactly(1);
        var order = inOrder(owners, exports, transactions);
        order.verify(owners).ofJob(7);
        order.verify(exports).changed(7);
        order.verify(transactions).commit(any());
    }

    @Test
    void shouldTellEachSessionTheItemsOfErasedResultsAndOfDocuments() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/8", "shared:5"));
        var told = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    JsonNode body = call.<JsonNode>getArgument(5).required("body");
                    assertThat(body.required("kind").asString()).isEqualTo("uncopy");
                    assertThat(body.required("from").asString()).isEqualTo("2026-01-01T00:00:00Z");
                    assertThat(Instant.parse(body.required("to").asString())).isAfter(at);
                    told.add(call.getArgument(2) + " " + body.required("items"));
                    return TAKEN;
                });
        var since = Instant.parse("2026-01-01T00:00:00Z");
        disconnects.forget(new ChecksErased(UUID.randomUUID(), 11, Set.of(4L, 3L), since));
        disconnects.forgetItems(11, Set.of(9L), since);
        disconnects.forget((ForgetLooks) events.getFirst());
        disconnects.forget(new ItemsErased(UUID.randomUUID(), 11, Set.of(6L), since, null));
        assertThat(told)
                .containsExactly(
                        "session:personal:11/8 [\"3\",\"4\"]",
                        "session:shared:5 [\"3\",\"4\"]",
                        "session:personal:11/8 [\"9\"]",
                        "session:shared:5 [\"9\"]",
                        "session:personal:11/8 [\"6\"]",
                        "session:shared:5 [\"6\"]");
    }

    /** A session that still has the source could write such a comment again. */
    @Test
    void shouldTakeTheSourceOffSharedWorkOnlyAfterEachSessionEndedIt() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("shared:5"));
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .thenReturn(TAKEN);
        var since = Instant.parse("2026-01-01T00:00:00Z");
        disconnects.forgetItems(11, Set.of(9L), since);
        var deleted = (ForgetLooks) events.removeFirst();

        assertThatThrownBy(() -> disconnects.forget(deleted)).isInstanceOf(ResponseStatusException.class);
        assertThat(events).isEmpty();
        disconnects.forget(deleted);

        assertThat(events).singleElement().isInstanceOfSatisfying(WorkForgotten.class, gone -> {
            assertThat(gone.items()).isEqualTo(Map.of(9L, since));
            assertThat(gone.to()).isEqualTo(copies.until());
        });
    }

    @Test
    void shouldNameEachItemOfALargeCollectionInSeveralInputs() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("shared:5"));
        var told = new ArrayList<String>();
        var keys = new HashSet<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    keys.add(call.getArgument(4));
                    call.<JsonNode>getArgument(5).at("/body/items").forEach(item -> told.add(item.asString()));
                    return TAKEN;
                });
        var items = LongStream.rangeClosed(1, 2_001).boxed().collect(Collectors.toSet());
        disconnects.forget(new ChecksErased(UUID.randomUUID(), 11, items, Instant.EPOCH));
        assertThat(keys).hasSize(3);
        assertThat(told).hasSize(2_001).doesNotHaveDuplicates();
    }

    /** The end of every look waits in the row, so the items of a later end add nothing. */
    @Test
    void shouldEndEveryLookWhenOneOfTheOpenEndsNamesNoItem() {
        var since = Instant.parse("2026-01-01T00:00:00Z");
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7"));
        assertThatThrownBy(
                        () -> disconnects.forget(new ForgetLooks(UUID.randomUUID(), 11, since, null, null, Map.of())))
                .isInstanceOf(ResponseStatusException.class);
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var told = new ArrayList<JsonNode>();
        when(runtime.post(any(), anyLong(), any(), any(), any(), any())).thenAnswer(call -> {
            told.add(call.<JsonNode>getArgument(5).required("body"));
            return TAKEN;
        });
        disconnects.forget(new ForgetLooks(UUID.randomUUID(), 11, since, null, null, Map.of()));
        assertThat(told)
                .singleElement()
                .satisfies(body -> assertThat(body.has("items")).isFalse());
        assertThat(marks.isMarked("personal:11/7")).isFalse();
    }

    @Test
    void shouldEndTheExportsBeforeItTellsAMentorThatAToolIsGone() {
        when(sessions.findPersonalSessions(11)).thenReturn(List.of("personal:11/7"));
        assertThatThrownBy(() -> disconnects.forget(stored())).isInstanceOf(ResponseStatusException.class);
        verify(exports).changed(7);
    }

    @Test
    void shouldTellEachMentorOfADeletedMessageAndTheRecordedEndOfAConnection() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findPersonalSessions(11)).thenReturn(List.of("personal:11/7", "personal:11/8"));
        var told = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    JsonNode envelope = call.getArgument(5);
                    told.add(call.getArgument(2) + " " + envelope.required("at").asString() + " "
                            + envelope.required("body"));
                    return json.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                });
        var recorded = Instant.parse("2026-01-01T00:00:00Z");
        disconnects.forgetMessage(11, "T", "D7", "1767225600.000001", recorded);
        disconnects.forgetTool(11, "T", recorded);
        disconnects.forget((ForgetMessage) events.getFirst());
        disconnects.forget((ForgetTool) events.getLast());
        var conversation = PersonalMessagePlaces.conversation(11, "T");
        var place = PersonalMessagePlaces.address(11, "T", "D7", "1767225600.000001");
        String message = (" 2026-01-01T00:00:00Z {\"kind\":\"unsaid\",\"nativeId\":\"%s\",\"surface\":"
                        + "{\"kind\":\"tool\",\"conversation\":\"%s\",\"place\":\"%s\"}}")
                .formatted(place, conversation, place);
        String tool = " 2026-01-01T00:00:00Z {\"kind\":\"forget\",\"connection\":\"%s\"}".formatted(conversation);
        assertThat(told)
                .containsExactly(
                        "session:personal:11/7" + message,
                        "session:personal:11/8" + message,
                        "session:personal:11/7" + tool,
                        "session:personal:11/8" + tool);
    }

    /** Without an account of the tool no message came over the connection, so no session hears of it. */
    @Test
    void shouldEraseTheAddressesOfAConnectionThatHasNoAccount() {
        disconnects.forgetTool(11, 5, null);

        verify(places).erase(new Receiver(11, 5));
        assertThat(events).isEmpty();
    }

    /** Nobody knows whose message it was. The people of another workspace keep their exports. */
    @Test
    void shouldEndTheExportsOfTheWorkspaceWhenAMessageWithoutAKnownSenderIsDeleted() {
        when(sessions.findPeople(11)).thenReturn(List.of(7L, 8L));
        when(sessions.findPeople(12)).thenReturn(List.of(9L));
        when(sessions.findPersonalSessions(11)).thenReturn(List.of("personal:11/7", "personal:11/8"));
        disconnects.forgetMessage(11, "T", "D7", "1767225600.000001", at);
        var event = (ForgetMessage) events.getFirst();
        verify(places).withdraw(11, "T", "D7", "1767225600.000001");
        verify(exports).withdrawReady(7);
        verify(exports).withdrawReady(8);
        // An export can become ready between the mark and the commit.
        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
        verify(exports).changed(7);
        verify(exports).changed(8);
        verifyNoMoreInteractions(exports);
    }

    @Test
    void shouldStayOpenWhileAMentorHasNotConfirmed() {
        var event = stored();
        when(sessions.findPersonalSessions(11)).thenReturn(List.of("personal:11/7"));
        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"));
        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldNeedNoRuntimeForAWorkspaceWithoutAMentor() {
        assertThatCode(() -> disconnects.forget(stored())).doesNotThrowAnyException();
    }

    /** The runtime can be away for hours, and until then nobody may download a copy of the erased words. */
    @Test
    void shouldWithdrawTheReadyExportsWithoutTheRuntime() {
        var from = Instant.parse("2026-01-01T00:00:00Z");
        var all = List.of("personal:11/7", "personal:11/8", "shared:4");
        when(sessions.findAddresses(11)).thenReturn(all);
        when(sessions.findPeople(11)).thenReturn(List.of(7L, 8L));
        new ErasureMarks(copies).mark(new PersonWorkErased(UUID.randomUUID(), 11, from, Set.of("4")));
        verify(sessions)
                .markCopies(
                        eq(11L),
                        aryEq(all.toArray(String[]::new)),
                        eq(from),
                        argThat(to -> to.isAfter(at)),
                        aryEq(new String[] {"4"}));
        verify(exports).withdrawReady(7);
        verify(exports).withdrawReady(8);
        verifyNoMoreInteractions(exports);
    }

    /** An export that was being built at the mark can have read the session before it. */
    @Test
    void shouldEndTheExportsOfAPersonBeforeItAsksTheirSession() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7", "shared:4"));
        when(runtime.post(eq("event"), eq(11L), any(), eq("system"), any(), any()))
                .thenReturn(TAKEN);
        disconnects.forget(
                new PersonWorkErased(UUID.randomUUID(), 11, Instant.parse("2026-01-01T00:00:00Z"), Set.of("4")));
        var order = inOrder(exports, runtime);
        order.verify(exports).changed(7);
        order.verify(runtime).post(any(), anyLong(), eq("session:personal:11/7"), any(), any(), any());
        order.verify(runtime).post(any(), anyLong(), eq("session:shared:4"), any(), any(), any());
        verifyNoMoreInteractions(exports);
        assertThat(marks.isMarked("personal:11/7")).isFalse();
    }

    /** The session gets the whole time that is open, and the mark stays until the session has confirmed it. */
    @Test
    void shouldKeepTheMarkUntilTheSessionHasEndedEverythingInIt() {
        var event = new PersonWorkErased(UUID.randomUUID(), 11, Instant.parse("2026-01-01T00:00:00Z"), Set.of("4"));
        when(sessions.findAddresses(11)).thenReturn(List.of("personal:11/7"));
        assertThatThrownBy(() -> disconnects.forget(event)).isInstanceOf(ResponseStatusException.class);
        assertThat(marks.isMarked("personal:11/7")).isTrue();
        verify(exports).changed(7);

        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var told = new ArrayList<String>();
        when(runtime.post(any(), anyLong(), any(), any(), any(), any())).thenAnswer(call -> {
            told.add(call.<JsonNode>getArgument(5).at("/body/from").asString());
            return TAKEN;
        });
        disconnects.forget(
                new PersonWorkErased(UUID.randomUUID(), 11, Instant.parse("2026-01-01T12:00:00Z"), Set.of("4")));
        assertThat(told).containsExactly("2026-01-01T00:00:00Z");
        assertThat(marks.isMarked("personal:11/7")).isFalse();
    }
}
