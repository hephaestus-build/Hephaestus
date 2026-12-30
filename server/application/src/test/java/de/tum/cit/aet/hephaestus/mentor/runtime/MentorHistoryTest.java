package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorHistory.EraseSession;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorHistoryTest {
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final MentorHistory history = new MentorHistory(
            mock(MentorAbsorption.class),
            new MentorRuntime(beans.getBeanProvider(RuntimeClient.class)),
            sessions,
            owners,
            events);
    private final JsonMapper json = new JsonMapper();

    private static SessionRecord mentor(long workspace, long account) {
        var row = mock(SessionRecord.class);
        when(row.getWorkspaceId()).thenReturn(workspace);
        when(row.getAddress()).thenReturn("mentor:" + workspace + "/" + account);
        return row;
    }

    @Test
    void shouldNameEachStoreBeforeItsRowIsGoneWhileTheRuntimeIsOffline() {
        var rows = List.of(mentor(11, 7), mentor(12, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        history.eraseAccount(7);
        var order = inOrder(owners, events, sessions);
        order.verify(owners).ofJob(7);
        order.verify(events).publishEvent((Object) new EraseSession(11, "mentor:11/7"));
        order.verify(events).publishEvent((Object) new EraseSession(12, "mentor:12/7"));
        order.verify(sessions).deleteByAccountId(7);
        assertThatThrownBy(() -> history.erase(new EraseSession(11, "mentor:11/7")))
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
        when(sessions.takeOfWorkspace(12)).thenReturn(List.of("mentor:12/8", "work:5"));
        new SessionPurgeContributor(sessions, events).deleteWorkspaceData(12L);
        var order = inOrder(events);
        order.verify(events).publishEvent((Object) new EraseSession(12, "mentor:12/8"));
        order.verify(events).publishEvent((Object) new EraseSession(12, "work:5"));

        var done = json.readTree("{\"ok\":true,\"value\":{\"state\":\"canceled\"}}");
        var mentor = MentorOperations.body("mentor:12/8").put("op", "erase").put("generation", 1);
        var work = MentorOperations.body("work:5").put("op", "erase").put("generation", 1);
        when(runtime.post("control", 12, "session:mentor:12/8", "system", 1, "PERSONAL", "erase", mentor))
                .thenReturn(done);
        when(runtime.post("control", 12, "session:work:5", "system", 1, "OPERATIONAL", "erase", work))
                .thenReturn(done, json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"));
        history.erase(new EraseSession(12, "mentor:12/8"));
        history.erase(new EraseSession(12, "work:5"));
        assertThatThrownBy(() -> history.erase(new EraseSession(12, "work:5")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldExportEachStoredSessionAlsoOfAWorkspaceThatThePersonLeft() {
        var runtime = mock(RuntimeClient.class);
        beans.registerSingleton("runtime", runtime);
        var rows = List.of(mentor(11, 7), mentor(12, 7));
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(rows);
        when(runtime.post(any(), eq(11L), any(), any(), eq(1L), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\",\"rows\":[]}}"));
        var body = MentorOperations.body(12, 7).put("op", "export").put("generation", 1);
        when(runtime.post("control", 12, "session:mentor:12/7", "account:7", 1, "PERSONAL", "export", body))
                .thenReturn(json.readTree("""
                        {"ok":true,"value":{"state":"finished","rows":[["note:1",{"text":"Use a small example"}]]}}
                        """));
        var result = history.sections(7, json).getFirst().value();
        assertThat(result.size()).isOne();
        assertThat(result.get(0).required("workspace").longValue()).isEqualTo(12);
    }
}
