package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository.Scope;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScmConversationWorkQueryTest extends BaseUnitTest {
    private final GitProviderRegistry actors = mock(GitProviderRegistry.class);
    private final RepositorySources sources = mock(RepositorySources.class);
    private final RepositoryReadAccess access = mock(RepositoryReadAccess.class);
    private final ConversationContextQueryRepository queries = mock(ConversationContextQueryRepository.class);
    private final ScmConversationWorkQuery work = new ScmConversationWorkQuery(
            actors,
            sources,
            new OwnWork(List.of(new SharedToolOwnWork(
                    queries,
                    mock(IssueRepository.class),
                    mock(IssueCommentRepository.class),
                    mock(PullRequestReviewRepository.class)))),
            access);

    @Test
    void shouldCountEachMirrorOnceAndExcludeGrantsFromEndedConnections() {
        when(sources.providerIds(1L)).thenReturn(Map.of(11L, 5L, 12L, 5L, 13L, 6L));
        when(actors.accountActors(2L))
                .thenReturn(List.of(
                        actor(21L, 5L, IntegrationKind.GITLAB),
                        actor(22L, 6L, IntegrationKind.GITHUB),
                        actor(23L, 7L, IntegrationKind.GITLAB)));
        var first = new Source(11L, 31L);
        var second = new Source(12L, 31L);
        var third = new Source(12L, 32L);
        var github = new Source(13L, 33L);
        when(access.features(1L, 2L))
                .thenReturn(Map.of(
                        first,
                        Set.of(Feature.CHANGES),
                        second,
                        Set.of(Feature.FILES),
                        third,
                        Feature.ALL,
                        github,
                        Feature.ALL,
                        new Source(14L, 34L),
                        Feature.ALL));
        var gitLabScope = new Reader(
                5L,
                IntegrationKind.GITLAB,
                List.of(21L),
                Map.of(first, Set.of(Feature.CHANGES), second, Set.of(Feature.FILES), third, Feature.ALL));
        assertThat(gitLabScope.repositories(Feature.CHANGES, Feature.FILES)).containsExactly(32L);
        assertThat(gitLabScope.repositories(Feature.CHANGES)).containsExactlyInAnyOrder(31L, 32L);
        assertThat(gitLabScope.repositories(Feature.ISSUES)).containsExactly(32L);
        var gitHubScope = new Reader(6L, IntegrationKind.GITHUB, List.of(22L), Map.of(github, Feature.ALL));
        var now = Instant.parse("2026-01-15T00:00:00Z");
        var weeks =
                new ConversationContextQueryRepository.Weeks(now.minusSeconds(1209600), now.minusSeconds(604800), now);
        when(queries.fetchUserCounts(1L, Scope.of(gitLabScope), true, weeks))
                .thenReturn(new ConversationUserCounts(1L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L));
        when(queries.fetchUserCounts(1L, Scope.of(gitHubScope), false, weeks))
                .thenReturn(new ConversationUserCounts(2L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L));

        assertThat(work.fetchUserCounts(1L, 2L, weeks.twoWeeksAgo(), weeks.weekAgo(), now))
                .contains(new ConversationUserCounts(3L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L));
    }

    @Test
    void shouldKeepWorkUnknownWithoutALinkOnAnActiveProvider() {
        assertThat(work.reach(1L, 2L)).isEqualTo(ConversationWorkQuery.Reach.NO_INSTANCE);
        when(sources.providerIds(1L)).thenReturn(Map.of(11L, 5L, 12L, 5L));
        when(actors.accountActors(2L)).thenReturn(List.of(actor(21L, 6L, IntegrationKind.GITLAB)));
        assertThat(work.reach(1L, 2L)).isEqualTo(ConversationWorkQuery.Reach.NOT_LINKED);
        assertThatThrownBy(() -> work.findAssignedOpenIssues(1L, 2L)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> work.findPendingReviewRequestPrs(1L, 2L)).isInstanceOf(NoSuchElementException.class);
        verifyNoInteractions(queries, access);
    }

    private static GitProviderRegistry.ActorProfile actor(long id, long provider, IntegrationKind kind) {
        return new GitProviderRegistry.ActorProfile(
                id, provider, kind.name(), "https://code.example", "1", "actor", "Actor", true);
    }
}
