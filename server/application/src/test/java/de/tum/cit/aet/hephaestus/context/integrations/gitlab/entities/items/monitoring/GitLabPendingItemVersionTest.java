package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

class GitLabPendingItemVersionTest extends BaseUnitTest {
    private final ItemIndexService items = mock();
    private final ItemEventService events = mock();
    private final MergeRequestRepository mergeRequests = mock();
    private final GitLabProjectAdmission admission = mock();
    private final GitLabMergeRequestReadinessReader reader = mock();
    private final GitLabMergeRequestReadiness readiness = mock();
    private final GitLabPendingItemVersion listener =
            new GitLabPendingItemVersion(items, events, mergeRequests, admission, reader, readiness);
    private final ItemEventVersionRequested request = new ItemEventVersionRequested(1L, UUID.randomUUID(), 2L);
    private final Project project = new Project();

    private void pending() {
        var item = new ItemRef(1L, 2L, ScmItemEvents.MERGE_REQUEST, 5L);
        when(items.find(1L, 2L)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(item, false)));
        when(events.unresolved(1L, 2L))
                .thenReturn(List.of(new ItemEventService.Unresolved(request.eventId(), EventType.OPENED, "head")));
        var mergeRequest = new MergeRequest();
        mergeRequest.setProject(project);
        mergeRequest.setIid(7);
        project.setPathWithNamespace("group/project");
        when(mergeRequests.selected(1L, 5L, 2L, item.kind())).thenReturn(Optional.of(mergeRequest));
    }

    @Test
    void shouldStopWhenTheOriginalConnectionEndedAndIgnoreItsSibling() {
        pending();
        var sibling = mock(GitLabProjectAdmission.ConnectionRead.class);
        when(sibling.connectionId()).thenReturn(6L);
        var read = new GitLabProjectAdmission.ProjectRead(sibling, 10L, 20L, 30L);
        when(admission.capture(1L, project))
                .thenThrow(new ConnectionEndedException(1L))
                .thenReturn(Optional.of(read));

        listener.on(request);
        listener.on(request);

        verifyNoInteractions(reader, readiness);
    }

    @Test
    void shouldKeepTheImportForTheReadAndReleaseItAfterAnOutage() {
        pending();
        var connection = mock(GitLabProjectAdmission.ConnectionRead.class);
        when(connection.connectionId()).thenReturn(5L);
        var read = new GitLabProjectAdmission.ProjectRead(connection, 10L, 20L, 30L);
        when(admission.capture(1L, project)).thenReturn(Optional.of(read));
        var outage = new TransientDataAccessResourceException("unavailable");
        when(reader.readForDiffBase(1L, "group/project", 7)).thenAnswer(invocation -> {
            assertThat(WorkReadTarget.connectionId(1L)).isEqualTo(5L);
            throw outage;
        });

        assertThatThrownBy(() -> listener.on(request)).isSameAs(outage);
        assertThat(WorkReadTarget.connectionId(1L)).isNull();
        verifyNoInteractions(readiness);
    }
}
