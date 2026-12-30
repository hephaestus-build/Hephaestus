package de.tum.cit.aet.hephaestus.mentor.integrations.gitlab.issuecomment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.mentor.scm.ReviewCommandPublisher;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PullRequestItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class GitLabReviewCommandsTest extends BaseUnitTest {
    private static final BotCommandReceivedEvent REQUEST = new BotCommandReceivedEvent(
            IntegrationKind.GITLAB,
            1L,
            88L,
            3L,
            90001L,
            4406174L,
            "gid://gitlab/MergeRequest/334047 gid://gitlab/Discussion/abc123def456");

    private final PullRequestItems items = mock(PullRequestItems.class);
    private final RepositoryMonitorQuery monitors = mock(RepositoryMonitorQuery.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final GitLabReviewCommands commands = new GitLabReviewCommands(new ReviewCommandPublisher(
            Optional.of(mock(StoredEvents.class)), mock(Removals.class), items, events, monitors));

    @Test
    void shouldAskForTheReviewThatAStoredCommentRequests() {
        workspaceItem();

        commands.onStored(stored(IntegrationKind.GITLAB));

        verify(events).publishEvent(REQUEST);
    }

    @Test
    void shouldAskOnlyForTheWorkspaceThatAloneFollowsTheRepositoryOfASyncedComment() {
        workspaceItem();
        when(monitors.workspacesMonitoring(3L, 60L)).thenReturn(List.of(1L)).thenReturn(List.of(1L, 2L));

        commands.onSynced(synced());
        commands.onSynced(synced());

        verify(events, times(1)).publishEvent(REQUEST);
    }

    @Test
    void shouldNotAskWhenTheWorkspaceHasNoItemForTheWork() {
        when(items.find(1L, 8L, 77L)).thenReturn(Optional.empty());

        commands.onStored(stored(IntegrationKind.GITLAB));

        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldLeaveTheCommentOfAnotherToolAlone() {
        commands.onStored(stored(IntegrationKind.GITHUB));

        verifyNoInteractions(items, events);
    }

    private void workspaceItem() {
        when(items.find(1L, 8L, 77L))
                .thenReturn(Optional.of(
                        new ItemRef(1L, 88L, new ItemKind("scm.pull_request"), 77L, null, null, 8L, "GITLAB")));
    }

    private static ReviewCommandStored stored(IntegrationKind tool) {
        return new ReviewCommandStored(
                tool, 1L, 8L, 3L, 77L, 90001L, 4406174L, "team/project", 2, 334047L, "abc123def456");
    }

    private static SyncedReviewCommand synced() {
        return new SyncedReviewCommand(
                IntegrationKind.GITLAB,
                1L,
                8L,
                77L,
                3L,
                90001L,
                4406174L,
                60L,
                "team/project",
                2,
                334047L,
                "gid://gitlab/Discussion/abc123def456",
                Instant.now());
    }
}
