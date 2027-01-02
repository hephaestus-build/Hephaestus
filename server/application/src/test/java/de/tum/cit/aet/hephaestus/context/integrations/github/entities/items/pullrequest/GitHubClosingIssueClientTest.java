package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubClosingIssueClientTest extends BaseUnitTest {

    @Mock
    private GitHubContent content;

    private GitHubContent.Data references(int from, int to, boolean more, String cursor) {
        String nodes = IntStream.rangeClosed(from, to)
                .mapToObj(n -> "{\"number\":" + n + "}")
                .collect(Collectors.joining(","));
        return new GitHubContent.Data("""
                {"node":{"closingIssuesReferences":{"nodes":[%s],"pageInfo":{"hasNextPage":%b,"endCursor":"%s"}}}}
                """.formatted(nodes, more, cursor), List.of());
    }

    @Test
    void shouldReadEveryPageBeforeReplacingTheEmbeddedReferences() {
        GHPullRequest pullRequest = pullRequest();
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), eq(GitHubContent.Waiter.SYNC)))
                .thenReturn(references(51, 150, true, "second"), references(151, 151, false, "end"));

        closingIssues().completeReferences(42L, pullRequest);

        verify(content, times(2)).read(any(), any(), any(), any());
        assertThat(pullRequest.getClosingIssuesReferences().getNodes())
                .extracting(GHIssue::getNumber)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 151).boxed().toList());
        assertThat(pullRequest.getClosingIssuesReferences().getPageInfo().getHasNextPage())
                .isFalse();
    }

    @Test
    void shouldKeepTheEmbeddedPageIncompleteWhenAFollowingPageFails() {
        GHPullRequest pullRequest = pullRequest();
        when(content.read(any(), any(), any(), any()))
                .thenReturn(new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));

        assertThatThrownBy(() -> closingIssues().completeReferences(42L, pullRequest))
                .isInstanceOf(IllegalStateException.class);
        assertThat(pullRequest.getClosingIssuesReferences().getNodes()).hasSize(50);
        assertThat(pullRequest.getClosingIssuesReferences().getPageInfo().getHasNextPage())
                .isTrue();
    }

    @Test
    void shouldKeepLinksWithoutRetryingAnUnreadableClosingEntry() {
        var pull = pullRequest();
        var page = references(51, 51, false, "end");
        var gap =
                new GitHubContent.Gap("node.closingIssuesReferences.nodes[0].number", GitHubContent.Failure.RETRYABLE);
        when(content.read(any(), any(), any(), any())).thenReturn(new GitHubContent.Data(page.text(), List.of(gap)));
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var reads = GitHubRepositoryPagesFixture.reads(content, coordinator);
        var client = new GitHubClosingIssueClient(reads);

        client.completeReferences(() -> GitHubRepositoryPagesFixture.grant(42L), GitHubContent.Waiter.SYNC, pull);
        verify(content).read(any(), eq("GetPullRequestClosingIssues"), any(), any());
        verifyNoInteractions(coordinator);
        assertThat(GitHubPullRequestDTO.fromPullRequest(pull))
                .extracting(GitHubPullRequestDTO::closingIssueNumbers)
                .isNull();
    }

    /** The page loop ends the sync with this stop, and then the next run starts at the same page. */
    @Test
    void shouldSayThatALimitStoppedTheReferences() {
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                .thenReturn(new GitHubContent.Failed(
                        new GitHubContent.Wait(Instant.now().plusSeconds(3600))));

        assertThatThrownBy(() -> closingIssues().completeReferences(42L, pullRequest()))
                .isInstanceOfSatisfying(
                        GitHubClosingIssueClient.UnreadableReferences.class,
                        failure -> assertThat(failure.stop).isEqualTo(Stop.RATE_LIMITED));
    }

    @Test
    void shouldStopWhenTheProviderRepeatsACursor() {
        GHPullRequest pullRequest = pullRequest();
        when(content.read(any(), any(), any(), any())).thenReturn(references(51, 51, true, "cursor"));

        assertThatThrownBy(() -> closingIssues().completeReferences(42L, pullRequest))
                .isInstanceOf(IllegalStateException.class);
        assertThat(pullRequest.getClosingIssuesReferences().getNodes()).hasSize(50);
    }

    @Test
    void shouldStopWhenPaginationMetadataIsMissing() {
        GHPullRequest pullRequest = pullRequest();
        GHIssueConnection incomplete = new GHIssueConnection();
        incomplete.setNodes(pullRequest.getClosingIssuesReferences().getNodes());
        pullRequest.setClosingIssuesReferences(incomplete);

        assertThatThrownBy(() -> closingIssues().completeReferences(42L, pullRequest))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldStopWhenTheNextCursorIsMissing() {
        GHPullRequest pullRequest = pullRequest();
        GHPageInfo info = new GHPageInfo();
        info.setHasNextPage(true);
        pullRequest.getClosingIssuesReferences().setPageInfo(info);

        assertThatThrownBy(() -> closingIssues().completeReferences(42L, pullRequest))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldSkipANullPullRequestNode() {
        closingIssues().completeReferences(42L, null);
        verifyNoInteractions(content);
    }

    private GitHubClosingIssueClient closingIssues() {
        return new GitHubClosingIssueClient(GitHubRepositoryPagesFixture.reads(content));
    }

    private static GHPullRequest pullRequest() {
        GHPullRequest pullRequest = new GHPullRequest();
        pullRequest.setId("PR_example");
        pullRequest.setClosingIssuesReferences(page(1, 50, true));
        return pullRequest;
    }

    private static GHIssueConnection page(int from, int to, boolean hasNextPage) {
        GHIssueConnection page = new GHIssueConnection();
        page.setNodes(IntStream.rangeClosed(from, to)
                .mapToObj(number -> {
                    GHIssue issue = new GHIssue();
                    issue.setNumber(number);
                    return issue;
                })
                .toList());
        GHPageInfo info = new GHPageInfo();
        info.setHasNextPage(hasNextPage);
        info.setEndCursor("cursor");
        page.setPageInfo(info);
        return page;
    }
}
