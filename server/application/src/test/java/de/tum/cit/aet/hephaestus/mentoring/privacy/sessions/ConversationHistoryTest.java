package de.tum.cit.aet.hephaestus.mentoring.privacy.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionSubject;
import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.ConversationHistory.EraseSession;
import de.tum.cit.aet.hephaestus.mentoring.sessions.CopyEnds;
import de.tum.cit.aet.hephaestus.mentoring.sessions.OpenEnds;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionAbsorption;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionRuntime;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecord;
import de.tum.cit.aet.hephaestus.mentoring.sessions.SessionRecordRepository;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.DeleteAgain;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ConversationHistoryTest {
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final ExportSources exports = mock(ExportSources.class);
    private final EventPublicationStore publications = mock(EventPublicationStore.class);
    private final CopyEnds copies = new CopyEnds(
            new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)),
            sessions,
            owners,
            exports,
            mock(TransactionTemplate.class),
            Clock.systemUTC());
    private final ConversationHistory history = new ConversationHistory(
            mock(PersonalSessionAbsorption.class),
            new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)),
            sessions,
            owners,
            events,
            copies,
            new OpenEnds(new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)), publications, copies));
    private final JsonMapper json = new JsonMapper();

    @BeforeEach
    void nothingIsMarked() {
        when(sessions.copiesGone(anyLong())).thenReturn("");
    }

    private static SessionRecord personal(long workspace, long account) {
        var row = mock(SessionRecord.class);
        when(row.getWorkspaceId()).thenReturn(workspace);
        when(row.getAddress()).thenReturn("personal:" + workspace + "/" + account);
        return row;
    }

    @Test
    void shouldNameEachStoreBeforeItsRowIsGoneWhileTheRuntimeIsOffline() {
        var rows = List.of(personal(11, 7), personal(12, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        history.eraseAccount(7);
        var order = inOrder(owners, events, sessions);
        order.verify(owners).ofJob(7);
        order.verify(events).publishEvent((Object) new EraseSession(11, "personal:11/7"));
        order.verify(events).publishEvent((Object) new EraseSession(12, "personal:12/7"));
        order.verify(sessions).deleteByAccountId(7);
        assertThatThrownBy(() -> history.erase(new EraseSession(11, "personal:11/7")))
                .isInstanceOf(ResponseStatusException.class);

        // An export without the runtime says that it is not complete.
        assertThatThrownBy(() -> history.sections(7, json))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(history.sections(8, json).getFirst().value().isNull()).isTrue();
    }

    @Test
    void shouldEraseTheMentorsAndTheWorkSessionsOfAPurgedWorkspace() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        when(sessions.takeOfWorkspace(12)).thenReturn(List.of("personal:12/8", "shared:5"));
        var copies = mock(CopyEnds.class);
        new SessionPurgeContributor(sessions, events, copies).deleteWorkspaceData(12L);
        verify(copies).withdrawExports(12);
        var order = inOrder(events);
        order.verify(events).publishEvent((Object) new EraseSession(12, "personal:12/8"));
        order.verify(events).publishEvent((Object) new EraseSession(12, "shared:5"));

        var done = json.readTree("{\"ok\":true,\"value\":{\"state\":\"canceled\"}}");
        var personal = PersonalSessionOperations.body("personal:12/8")
                .put("op", "erase")
                .put("generation", 1);
        var work = PersonalSessionOperations.body("shared:5").put("op", "erase").put("generation", 1);
        when(runtime.post("control", 12, "session:personal:12/8", "system", "erase", personal))
                .thenReturn(done);
        when(runtime.post("control", 12, "session:shared:5", "system", "erase", work))
                .thenReturn(done, json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"));
        history.erase(new EraseSession(12, "personal:12/8"));
        history.erase(new EraseSession(12, "shared:5"));
        assertThatThrownBy(() -> history.erase(new EraseSession(12, "shared:5")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldExportEachStoredSessionAlsoOfAWorkspaceThatThePersonLeft() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var rows = List.of(personal(11, 7), personal(12, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        when(runtime.post(any(), eq(11L), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[]}}"));
        var body = PersonalSessionOperations.body(12, 7).put("op", "export").put("generation", 1);
        when(runtime.post("control", 12, "session:personal:12/7", "account:7", "export", body))
                .thenReturn(json.readTree("""
                        {"ok":true,"value":{"state":"finished","rows":[["note:1",{"text":"Use a small example"}]]}}
                        """));
        var result = history.sections(7, json).getFirst().value();
        assertThat(result.size()).isOne();
        assertThat(result.get(0).required("workspace").longValue()).isEqualTo(12);
    }

    /** The erasure of another person has reached the row, and not yet the session. */
    @Test
    void shouldEndTheCopiesInASessionBeforeItsExport() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var row = personal(11, 7);
        when(row.getCopiesGoneFrom()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(row.getCopiesGoneTo()).thenReturn(Instant.parse("2026-01-02T00:00:00Z"));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(List.of(row));
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"));
        assertThatThrownBy(() -> history.sections(7, json)).isInstanceOf(ResponseStatusException.class);
        verify(runtime, never()).post(eq("control"), anyLong(), any(), any(), any(), any());

        when(runtime.post(eq("event"), eq(11L), eq("session:personal:11/7"), eq("system"), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"position\":1}}"));
        when(runtime.post(eq("control"), eq(11L), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[]}}"));
        history.sections(7, json);
        var order = inOrder(runtime);
        order.verify(runtime, times(2)).post(eq("event"), anyLong(), any(), any(), any(), any());
        order.verify(runtime).post(eq("control"), anyLong(), any(), any(), any(), any());
    }

    /** A session that is erased has no copy to end, and one that did not answer can still have it. */
    @ParameterizedTest
    @CsvSource({"gone, true", "denied, true", "unavailable, false"})
    void shouldExportPastAnErasedSessionOnly(String refusal, boolean exported) {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var row = personal(11, 7);
        when(row.getCopiesGoneFrom()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(row.getCopiesGoneTo()).thenReturn(Instant.parse("2026-01-02T00:00:00Z"));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(List.of(row));
        when(runtime.post(eq("event"), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"" + refusal + "\"}"));
        when(runtime.post(eq("control"), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[]}}"));

        if (exported)
            assertThat(history.sections(7, json).getFirst().value().isNull()).isTrue();
        else assertThatThrownBy(() -> history.sections(7, json)).isInstanceOf(ResponseStatusException.class);

        verify(runtime, times(exported ? 1 : 0)).post(eq("control"), anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldRefuseTheExportWhenAnErasureCameWhileItReadThePages() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var rows = List.of(personal(11, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(
                        json.readTree(
                                "{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[[\"note:1\",{\"text\":\"Erased\"}]]}}"));
        when(sessions.copiesGone(7)).thenReturn("", "personal:11/7 2026-01-01 2026-01-02 {4}");
        assertThatThrownBy(() -> history.sections(7, json)).isInstanceOf(ResponseStatusException.class);

        when(sessions.copiesGone(7)).thenReturn("");
        assertThat(history.sections(7, json).getFirst().value().size()).isOne();

        // A tool is disconnected while the pages are read, and Hephaestus has not heard of it.
        when(publications.open(eq(11L), any()))
                .thenReturn(Map.of())
                .thenReturn(Map.of(UUID.randomUUID(), new ForgetTool(UUID.randomUUID(), 11, "T", Instant.EPOCH)));
        assertThatThrownBy(() -> history.sections(7, json)).isInstanceOf(ResponseStatusException.class);
    }

    /** The runtime was away longer than a listener tries, so nobody tells the session any more. */
    @Test
    void shouldTellTheSessionWhatIsStillOpenAndThenExportIt() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var rows = List.of(personal(11, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        var left = new LinkedHashMap<UUID, Object>();
        left.put(UUID.randomUUID(), new PersonWorkErased(UUID.randomUUID(), 11, Instant.EPOCH, Set.of("4")));
        left.put(
                UUID.randomUUID(),
                new DeleteAgain(UUID.randomUUID(), 11, "personal:11/8", "page", null, Instant.EPOCH));
        left.put(UUID.randomUUID(), SessionSubject.erased(11, "personal:11/7", "9"));
        when(publications.open(eq(11L), any())).thenReturn(left);
        when(runtime.post(eq("control"), anyLong(), any(), any(), any(), any()))
                .thenReturn(
                        json.readTree(
                                "{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[[\"note:1\",{\"text\":\"Kept\"}]]}}"));
        when(runtime.post(eq("event"), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"unavailable\"}"));
        assertThatThrownBy(() -> history.sections(7, json)).isInstanceOf(ResponseStatusException.class);
        verify(runtime, never()).post(eq("control"), anyLong(), any(), any(), any(), any());

        var told = new ArrayList<String>();
        when(runtime.post(eq("event"), eq(11L), eq("session:personal:11/7"), eq("system"), any(), any()))
                .thenAnswer(call -> {
                    told.add(call.<JsonNode>getArgument(5)
                            .required("body")
                            .required("kind")
                            .asString());
                    return json.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                });
        assertThat(history.sections(7, json).getFirst().value().size()).isOne();
        // What another personal session must delete is not told here.
        assertThat(told).containsExactly("uncopy", "erase");
    }
}
