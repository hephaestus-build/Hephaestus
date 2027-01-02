package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHClosedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHReviewRequestedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitHubTimelineDecodingTest extends BaseUnitTest {

    @Test
    void shouldReadTimelineEventsAlongsideCommentsAndCommitsWithoutTypeNames() {
        var mapper = GitHubGraphQlTestMapper.create();
        var issue = mapper.readValue("""
            {"timelineItems":{"nodes":[{"__typename":"ClosedEvent"}]},
             "comments":{"nodes":[{"id":"comment"}]}}
            """, GHIssue.class);
        assertThat(issue.getTimelineItems().getNodes()).singleElement().isInstanceOf(GHClosedEvent.class);
        assertThat(issue.getComments().getNodes().getFirst().getId()).isEqualTo("comment");

        var pull = mapper.readValue("""
            {"timelineItems":{"nodes":[{"__typename":"ReviewRequestedEvent"},{"__typename":"ClosedEvent"}]},
             "reviewThreads":{"nodes":[{"id":"thread"}]},
             "commits":{"nodes":[{"commit":{"oid":"abc123"}}]}}
            """, GHPullRequest.class);
        assertThat(pull.getTimelineItems().getNodes())
                .hasExactlyElementsOfTypes(GHReviewRequestedEvent.class, GHClosedEvent.class);
        assertThat(pull.getReviewThreads().getNodes().getFirst().getId()).isEqualTo("thread");
        assertThat(pull.getCommits().getNodes().getFirst().getCommit().getOid()).isEqualTo("abc123");
    }
}
