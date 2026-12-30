package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorHistory.EraseHistory;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorHistoryTest {
    @Test
    void shouldPreserveErasuresAndRefuseAnIncompleteExportWhenTheRuntimeIsOffline() {
        var clients = new DefaultListableBeanFactory().getBeanProvider(RuntimeClient.class);
        var memberships = mock(WorkspaceMemberships.class);
        var people = mock(MembershipPageQuery.class);
        var events = new ArrayList<>();
        var history = new MentorHistory(
                mock(MentorAbsorption.class), new MentorRuntime(clients), memberships, people, events::add);
        when(memberships.workspaceIds(7)).thenReturn(List.of(11L, 12L));
        when(people.isCurrentMember(11, 7)).thenReturn(true);
        when(people.accountIdsEverJoined(12)).thenReturn(List.of(7L, 8L));

        assertThatThrownBy(() -> history.sections(7, new JsonMapper()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        history.eraseAccount(7);
        assertThat(events).containsExactly(new EraseHistory(11, 7), new EraseHistory(12, 7));
        assertThatThrownBy(() -> history.erase(new EraseHistory(11, 7))).isInstanceOf(ResponseStatusException.class);
        events.clear();
        history.deleteWorkspaceData(12L);
        assertThat(events).containsExactly(new EraseHistory(12, 7), new EraseHistory(12, 8));
        when(memberships.workspaceIds(8)).thenReturn(List.of(12L));
        assertThat(history.sections(8, new JsonMapper()).getFirst().value().isNull())
                .isTrue();
    }

    @Test
    void exportsOnlyCurrentMembershipsButPurgesFormerMembershipsToo() {
        var runtime = mock(RuntimeClient.class);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", runtime);
        var clients = beans.getBeanProvider(RuntimeClient.class);
        var memberships = mock(WorkspaceMemberships.class);
        var people = mock(MembershipPageQuery.class);
        var events = new ArrayList<>();
        var history = new MentorHistory(
                mock(MentorAbsorption.class), new MentorRuntime(clients), memberships, people, events::add);
        when(memberships.workspaceIds(7)).thenReturn(List.of(11L, 12L));
        when(people.isCurrentMember(11, 7)).thenReturn(true);
        var mapper = new JsonMapper();
        var body = MentorOperations.body(11, 7).put("op", "export").put("generation", 1);
        when(runtime.post("control", 11, "session:mentor:11/7", "account:7", 1, "PERSONAL", "export", body))
                .thenReturn(mapper.readTree("""
            {"ok":true,"value":{"state":"finished","rows":[["note:1",{"text":"Use a small example"}]]}}
            """));
        var result = history.sections(7, mapper).getFirst().value();
        assertThat(result.size()).isOne();
        assertThat(result.get(0).required("workspace").longValue()).isEqualTo(11);
        history.eraseAccount(7);
        assertThat(events).containsExactly(new EraseHistory(11, 7), new EraseHistory(12, 7));
        events.clear();
        when(people.accountIdsEverJoined(12)).thenReturn(List.of(7L, 8L));
        history.deleteWorkspaceData(12L);
        assertThat(events).containsExactly(new EraseHistory(12, 7), new EraseHistory(12, 8));
    }
}
