package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemRowFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GitHubCommentErasureTest extends BaseUnitTest {
    private static ScmItemQueryRepository.Node held(long workspaceId, long itemId) {
        var repository = ScmItemRowFixtures.repository(workspaceId, 1, 2, "GITHUB", 1);
        return ScmItemRowFixtures.work(repository, itemId, ScmItemEvents.PULL_REQUEST, 4);
    }

    private final ScmItemRows items = mock(ScmItemRows.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final List<Object> events = new ArrayList<>();
    private final GitHubCommentErasure listener =
            new GitHubCommentErasure(new CommentErasure(items, events::add), pullRequests);

    @Test
    void withdrawsEachCopyOfADeletedLineCommentThroughTheNumberOfItsPullRequest() {
        when(pullRequests.findIdByNativeId(2, 4)).thenReturn(Optional.of(7L));
        when(items.commented(7)).thenReturn(List.of(held(1, 8), held(3, 9)));

        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(5L, 4L, "node", from(IdentityProviderType.GITHUB)));

        assertThat(events)
                .containsExactly(
                        new SourceErased(1, CommentErasure.key(1, 8, 5)),
                        new SourceErased(3, CommentErasure.key(3, 9, 5)));
    }

    @Test
    void withdrawsADeletedCommentThroughOurRowOfItsPullRequest() {
        when(items.commented(4)).thenReturn(List.of(held(1, 8)));

        listener.deleted(new ScmDomainEvent.CommentDeleted(5L, 4L, "node", from(IdentityProviderType.GITHUB)));

        assertThat(events).containsExactly(new SourceErased(1, CommentErasure.generalKey(1, 8, 5)));
    }

    /** That event names the comment by our row, so its number would name another comment here. */
    @Test
    void leavesTheCommentsOfAnotherToolAlone() {
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(5L, 4L, "6", from(IdentityProviderType.GITLAB)));
        listener.deleted(new ScmDomainEvent.CommentDeleted(5L, 4L, "6", from(IdentityProviderType.GITLAB)));

        verifyNoInteractions(items, pullRequests);
        assertThat(events).isEmpty();
    }

    private static EventContext from(IdentityProviderType provider) {
        return EventContext.forSync(1L, new RepositoryRef(2L, "example/test", "main"), provider, Instant.EPOCH);
    }
}
