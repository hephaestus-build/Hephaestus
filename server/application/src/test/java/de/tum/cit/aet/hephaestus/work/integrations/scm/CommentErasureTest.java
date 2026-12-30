package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceQuery;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommentErasureTest extends BaseUnitTest {
    private record Import(long getWorkspaceId, long getItemId) implements ScmItemSourceQuery.WorkspaceItem {}

    @Test
    void withdrawsEachCopyOfTheDeletedCommentThroughItsOwnParent() {
        var items = mock(ScmItemSourceQuery.class);
        var events = new ArrayList<Object>();
        var listener = new CommentErasure(items, events::add);
        when(items.commentItems(2, "GITHUB", 4, true)).thenReturn(List.of(new Import(1, 8), new Import(3, 9)));
        var repo = new RepositoryRef(2L, "example/test", "main");
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(
                50L, 40L, null, EventContext.forSync(1L, repo, IdentityProviderType.GITLAB, Instant.EPOCH)));
        assertThat(events).isEmpty();
        when(items.commentItems(2, "GITLAB", 40, false)).thenReturn(List.of(new Import(1, 8)));
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(
                50L, 40L, "5", EventContext.forSync(1L, repo, IdentityProviderType.GITLAB, Instant.EPOCH)));
        assertThat(events).containsExactly(new SourceErased(1, CommentErasure.key(1, 8, 5)));
        events.clear();
        listener.deleted(new ScmDomainEvent.ReviewCommentDeleted(
                5L, 4L, null, EventContext.forSync(1L, repo, IdentityProviderType.GITHUB, Instant.EPOCH)));
        assertThat(events)
                .containsExactly(
                        new SourceErased(1, CommentErasure.key(1, 8, 5)),
                        new SourceErased(3, CommentErasure.key(3, 9, 5)));
        assertThat(CommentErasure.key(1, 8, 5))
                .isNotIn(
                        CommentErasure.key(3, 8, 5),
                        CommentErasure.key(1, 9, 5),
                        CommentErasure.key(1, 8, 6),
                        CommentErasure.generalKey(1, 8, 5));
        events.clear();
        when(items.commentItems(2, "GITHUB", 4, false)).thenReturn(List.of(new Import(1, 8)));
        listener.deleted(new ScmDomainEvent.CommentDeleted(
                5L, 4L, null, EventContext.forSync(1L, repo, IdentityProviderType.GITHUB, Instant.EPOCH)));
        assertThat(events).containsExactly(new SourceErased(1, CommentErasure.generalKey(1, 8, 5)));
    }
}
