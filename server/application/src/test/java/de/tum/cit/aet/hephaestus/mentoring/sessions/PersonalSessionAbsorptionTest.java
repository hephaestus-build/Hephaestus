package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.ConversationHistory;
import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.SessionAbsorptionContributor;
import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PersonalSessionAbsorptionTest {
    @Test
    void shouldKeepTheFenceAndScheduleErasureWhenTheRuntimeIsOffline() {
        var clients = new DefaultListableBeanFactory().getBeanProvider(RuntimeClient.class);
        var sessions = mock(SessionRecordRepository.class);
        when(sessions.takeOfAbsorbed(9, 7)).thenReturn(List.of(11L));
        var events = new ArrayList<>();
        var publications = mock(EventPublicationStore.class);
        var listener = new PersonalSessionAbsorption(new PersonalSessionRuntime(clients), publications);
        new SessionAbsorptionContributor(sessions, events::add).absorb(7, 9);
        var transfer = new PersonalSessionAbsorption.Transfer(11, 9, 7);
        assertThat(events).containsExactly(transfer);
        when(publications.hasOpenTransfer(PersonalSessionAbsorption.Transfer.class, 11, 7))
                .thenReturn(true);
        assertThatThrownBy(() -> listener.transfer(transfer))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> listener.check(11, 7)).isInstanceOf(ResponseStatusException.class);
        // Only the absorbed account had a session here. The account that stays has its row, so an erasure finds it.
        var row = mock(SessionRecord.class);
        when(row.getWorkspaceId()).thenReturn(11L);
        when(row.getAddress()).thenReturn("personal:11/7");
        when(sessions.findByAccountIdOrderByAddress(7)).thenReturn(List.of(row));
        var history = new ConversationHistory(
                listener,
                new PersonalSessionRuntime(clients),
                sessions,
                mock(OwnerScope.class),
                events::add,
                mock(CopyEnds.class),
                mock(OpenEnds.class));
        when(sessions.copiesGone(7)).thenReturn("");
        assertThatThrownBy(() -> history.sections(7, new JsonMapper())).isInstanceOf(ResponseStatusException.class);
        history.eraseAccount(7);
        assertThat(events).containsExactly(transfer, new ConversationHistory.EraseSession(11, "personal:11/7"));
    }

    @Test
    void shouldResumeTheSameTransferWhenAnAcknowledgementIsLost() {
        var runtime = mock(RuntimeClient.class);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", runtime);
        var listener = new PersonalSessionAbsorption(
                new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class)),
                mock(EventPublicationStore.class));
        var json = new JsonMapper();
        var body = json.readTree("""
                {"op":"absorb","generation":1,"owner":{"kind":"session","address":"personal:11/7"},"source":"9"}
                """);
        var running = json.readTree("""
                {"ok":true,"value":{"state":"running","progress":3}}
                """);
        when(runtime.post("control", 11, "session:personal:11/7", "system", "absorb/9", body))
                .thenReturn(running)
                .thenReturn(running)
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"))
                .thenReturn(running)
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\"}}"));
        var transfer = new PersonalSessionAbsorption.Transfer(11, 9, 7);
        assertThatThrownBy(() -> listener.transfer(transfer)).isInstanceOf(IllegalStateException.class);
        verify(runtime, times(2)).post("control", 11, "session:personal:11/7", "system", "absorb/9", body);
        assertThatThrownBy(() -> listener.transfer(transfer)).isInstanceOf(IllegalStateException.class);
        listener.transfer(transfer);
        verify(runtime, times(5)).post("control", 11, "session:personal:11/7", "system", "absorb/9", body);
    }
}
