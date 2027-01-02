package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRowFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitHubCommentErasureTest extends BaseUnitTest {
    private static ScmItemQueryRepository.Node held(long workspaceId, long itemId) {
        var repository = ScmItemRowFixtures.repository(workspaceId, 1, 2, "GITHUB", 1);
        return ScmItemRowFixtures.work(repository, itemId, ScmItemEvents.PULL_REQUEST, 4);
    }

    private final ScmItemRows items = mock(ScmItemRows.class);
    private final List<Object> events = new ArrayList<>();
    private final DeletedComments deleted = mock(DeletedComments.class);
    private final GitHubCommentErasure listener =
            new GitHubCommentErasure(new CommentErasure(items, events::add), deleted);

    @Test
    void withdrawsOnlyTheReceivingWorkspaceCopyOfADeletedLineComment() {
        when(items.commented(1, 4)).thenReturn(List.of(held(1, 8)));

        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(5L, 4L, "node", from(IdentityProviderType.GITHUB)));

        verify(deleted).mark(1L, 4L, List.of("review:5"));
        assertThat(events).containsExactly(new SourceErased(1, CommentErasure.key(1, 8, 5)));
    }

    @Test
    void withdrawsTheCopyOfADeletedGeneralComment() {
        when(items.commented(1, 4)).thenReturn(List.of(held(1, 8)));

        listener.deleted(new ScmDomainEvent.CommentDeleted(5L, 4L, "node", from(IdentityProviderType.GITHUB)));

        verify(deleted).mark(1L, 4L, List.of("issue:5"));
        assertThat(events).containsExactly(new SourceErased(1, CommentErasure.generalKey(1, 8, 5)));
    }

    /** That event names the comment by our row, so its number would name another comment here. */
    @Test
    void leavesTheCommentsOfAnotherToolAlone() {
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(5L, 4L, "6", from(IdentityProviderType.GITLAB)));
        listener.deleted(new ScmDomainEvent.CommentDeleted(5L, 4L, "6", from(IdentityProviderType.GITLAB)));

        verifyNoInteractions(items, deleted);
        assertThat(events).isEmpty();
    }

    private static EventContext from(IdentityProviderType provider) {
        return EventContext.forSync(1L, new RepositoryRef(2L, "example/test", "main"), provider, Instant.EPOCH);
    }
}
