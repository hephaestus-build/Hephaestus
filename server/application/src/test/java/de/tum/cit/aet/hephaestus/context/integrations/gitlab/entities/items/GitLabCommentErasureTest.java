package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.CommentErasure;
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

class GitLabCommentErasureTest extends BaseUnitTest {
    private static ScmItemQueryRepository.Node held(long workspaceId, long itemId) {
        var repository = ScmItemRowFixtures.repository(workspaceId, 1, 2, "GITLAB", 1);
        return ScmItemRowFixtures.work(repository, itemId, ScmItemEvents.MERGE_REQUEST, 40);
    }

    private final ScmItemRows items = mock(ScmItemRows.class);
    private final List<Object> events = new ArrayList<>();
    private final GitLabCommentErasure listener = new GitLabCommentErasure(new CommentErasure(items, events::add));

    @Test
    void withdrawsTheCopyOfADeletedNoteByTheNumberThatGitLabGaveIt() {
        when(items.commented(1, 40)).thenReturn(List.of(held(1, 8)));

        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(50L, 40L, "5", from(IdentityProviderType.GITLAB)));
        listener.deleted(new ScmDomainEvent.CommentDeleted(50L, 40L, "6", from(IdentityProviderType.GITLAB)));

        assertThat(events)
                .containsExactly(
                        new SourceErased(1, CommentErasure.key(1, 8, 5)),
                        new SourceErased(1, CommentErasure.generalKey(1, 8, 6)));
    }

    /** Our row is no number of GitLab, so without that number the event names no copy. */
    @Test
    void namesNoCopyWithoutTheNumberOfGitLabOrForAnotherTool() {
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(50L, 40L, null, from(IdentityProviderType.GITLAB)));
        listener.deleted(new ScmDomainEvent.CommentDeleted(50L, 40L, "5", from(IdentityProviderType.GITHUB)));

        verifyNoInteractions(items);
        assertThat(events).isEmpty();
    }

    private static EventContext from(IdentityProviderType provider) {
        return EventContext.forSync(1L, new RepositoryRef(2L, "example/test", "main"), provider, Instant.EPOCH);
    }
}
