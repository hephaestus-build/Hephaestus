package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

class GitLabPendingItemVersionTest extends BaseUnitTest {
    private final ItemIndexService items = mock();
    private final ItemEventService events = mock();
    private final PullRequestRepository pulls = mock();
    private final GitLabProjectAdmission admission = mock();
    private final GitLabMergeRequestReadinessReader reader = mock();
    private final GitLabMergeRequestReadiness readiness = mock();
    private final GitLabPendingItemVersion listener =
            new GitLabPendingItemVersion(items, events, pulls, admission, reader, readiness);
    private final ItemEventVersionRequested request = new ItemEventVersionRequested(1L, UUID.randomUUID(), 2L);
    private final Repository repository = new Repository();

    private void pending() {
        var item = new ItemRef(1L, 2L, ScmItemEvents.PULL_REQUEST, 3L, 4L, null, 5L, "GITLAB");
        when(items.find(1L, 2L)).thenReturn(Optional.of(new ItemIndexService.IndexedItem(item, false, 5L)));
        when(events.unresolved(1L, 2L))
                .thenReturn(List.of(
                        new ItemEventService.Unresolved(request.eventId(), ScmItemEvents.PULL_REQUEST_OPENED, "head")));
        var pull = new PullRequest();
        pull.setRepository(repository);
        pull.setNumber(7);
        repository.setNameWithOwner("group/project");
        when(pulls.findByIdWithRepository(3L)).thenReturn(Optional.of(pull));
    }

    @Test
    void shouldStopWhenTheOriginalConnectionEndedAndIgnoreItsSibling() {
        pending();
        var sibling = mock(GitLabProjectAdmission.ConnectionRead.class);
        when(sibling.connectionId()).thenReturn(6L);
        var project = new GitLabProjectAdmission.ProjectRead(sibling, 10L, 20L, 30L);
        when(admission.capture(1L, repository))
                .thenThrow(new ConnectionEndedException(1L))
                .thenReturn(Optional.of(project));

        listener.on(request);
        listener.on(request);

        verifyNoInteractions(reader, readiness);
    }

    @Test
    void shouldKeepTheImportForTheReadAndReleaseItAfterAnOutage() {
        pending();
        var connection = mock(GitLabProjectAdmission.ConnectionRead.class);
        when(connection.connectionId()).thenReturn(5L);
        var project = new GitLabProjectAdmission.ProjectRead(connection, 10L, 20L, 30L);
        when(admission.capture(1L, repository)).thenReturn(Optional.of(project));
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
