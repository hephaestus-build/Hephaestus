package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorAbsorptionTest {
    @Test
    void shouldKeepTheFenceAndScheduleErasureWhenTheRuntimeIsOffline() {
        var clients = new DefaultListableBeanFactory().getBeanProvider(RuntimeClient.class);
        var memberships = mock(WorkspaceMemberships.class);
        when(memberships.workspaceIds(9)).thenReturn(List.of(11L));
        when(memberships.workspaceIds(7)).thenReturn(List.of(11L));
        var events = new ArrayList<>();
        var publications = mock(EventPublicationStore.class);
        var listener = new MentorAbsorption(new MentorRuntime(clients), memberships, events::add, publications);
        listener.absorb(7, 9);
        var transfer = new MentorAbsorption.Transfer(11, 9, 7);
        assertThat(events).containsExactly(transfer);
        when(publications.hasOpenTransfer(MentorAbsorption.Transfer.class, 11, 7))
                .thenReturn(true);
        assertThatThrownBy(() -> listener.transfer(transfer))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> listener.check(11, 7)).isInstanceOf(ResponseStatusException.class);
        var people = mock(MembershipPageQuery.class);
        when(people.isCurrentMember(11, 7)).thenReturn(true);
        var history = new MentorHistory(listener, new MentorRuntime(clients), memberships, people, events::add);
        assertThatThrownBy(() -> history.sections(7, new JsonMapper())).isInstanceOf(ResponseStatusException.class);
        history.eraseAccount(7);
        assertThat(events).containsExactly(transfer, new MentorHistory.EraseHistory(11, 7));
    }

    @Test
    void shouldResumeTheSameTransferWhenAnAcknowledgementIsLost() {
        var runtime = mock(RuntimeClient.class);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", runtime);
        var listener = new MentorAbsorption(
                new MentorRuntime(beans.getBeanProvider(RuntimeClient.class)),
                mock(WorkspaceMemberships.class),
                mock(ApplicationEventPublisher.class),
                mock(EventPublicationStore.class));
        var json = new JsonMapper();
        var body = json.readTree("""
                {"op":"absorb","generation":1,"owner":{"kind":"session","address":"mentor:11/7"},"source":"9"}
                """);
        var running = json.readTree("""
                {"ok":true,"value":{"state":"running","progress":3}}
                """);
        when(runtime.post("control", 11, "session:mentor:11/7", "system", 1, "PERSONAL", "absorb/9", body))
                .thenReturn(running)
                .thenReturn(running)
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"))
                .thenReturn(running)
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\"}}"));
        var transfer = new MentorAbsorption.Transfer(11, 9, 7);
        assertThatThrownBy(() -> listener.transfer(transfer)).isInstanceOf(IllegalStateException.class);
        verify(runtime, times(2)).post("control", 11, "session:mentor:11/7", "system", 1, "PERSONAL", "absorb/9", body);
        assertThatThrownBy(() -> listener.transfer(transfer)).isInstanceOf(IllegalStateException.class);
        listener.transfer(transfer);
        verify(runtime, times(5)).post("control", 11, "session:mentor:11/7", "system", 1, "PERSONAL", "absorb/9", body);
    }
}
