package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GitHubPlanningQueriesTest extends BaseUnitTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TOPIC = """
            {"repository":{"databaseId":7,"hasDiscussionsEnabled":true,"discussions":{"totalCount":1,
              "nodes":[{"id":"D","updatedAt":"2026-01-01T00:00:00Z","labels":null}],"pageInfo":{"hasNextPage":false}}}}
            """;
    private static final String COMMENTS = """
            {"node":{"id":"D","updatedAt":"2026-01-01T00:00:00Z","comments":{"totalCount":1,
                "nodes":[{"id":"C","updatedAt":"2026-01-01T00:00:00Z","isMinimized":false,
                  "deletedAt":"2026-01-01T00:00:00Z","replies":{"totalCount":2}}],
                "pageInfo":{"hasNextPage":false}}}}
            """;
    private static final String REPLIES = """
            {"node":{"id":"C","updatedAt":"2026-01-01T00:00:00Z","replies":{"totalCount":2,
                "nodes":[{"id":"R1","replyTo":{"id":"C"},"isMinimized":false,"deletedAt":null}],
                "pageInfo":{"hasNextPage":true,"endCursor":"next"}}}}
            """;

    @Test
    void shouldKeepRepliesOnTheDeletedParentAndPageThemIndependently() {
        var pages = new ArrayDeque<>(
                List.of(TOPIC, COMMENTS, REPLIES, REPLIES.replace("R1", "R2").replace("true", "false")));
        var queries = new GitHubPlanningQueries((doc, variables) -> {
            if (pages.size() == 1)
                assertThat(variables).containsEntry("id", "C").containsEntry("after", "next");
            return JSON.readTree(pages.removeFirst());
        });
        var topic = queries.discussions("org/repo", 7).getFirst();
        assertThat(topic.comments()).extracting(GitHubPlanningQueries::id).containsExactly("C", "R1", "R2");
        assertThat(pages).isEmpty();
    }

    @Test
    void shouldContinueDiscussionLabelsFromTheEmbeddedPage() {
        var labels = """
                {"totalCount":2,"pageInfo":{"hasNextPage":true,"endCursor":"more"},"nodes":[{"id":"L","name":"support"}]}
                """;
        var first = TOPIC.replace("\"labels\":null", "\"labels\":" + labels);
        var pages = new ArrayDeque<>(List.of(first, """
                {"node":{"id":"D","updatedAt":"2026-01-01T00:00:00Z","comments":{"totalCount":0,
                  "nodes":[],"pageInfo":{"hasNextPage":false}}}}
                """, """
                {"node":{"id":"D","updatedAt":"2026-01-01T00:00:00Z","labels":{"totalCount":2,
                  "nodes":[{"id":"L2","name":"urgent"}],"pageInfo":{"hasNextPage":false}}}}
                """));
        var queries = new GitHubPlanningQueries((doc, variables) -> {
            if (pages.size() == 1)
                assertThat(variables).containsEntry("id", "D").containsEntry("after", "more");
            return JSON.readTree(pages.removeFirst());
        });
        var topic = queries.discussions("org/repo", 7).getFirst();
        assertThat(topic.labels()).extracting(GitHubPlanningQueries::id).containsExactly("L", "L2");
        assertThat(pages).isEmpty();
    }

    @Test
    void shouldRejectAnIncompleteOrMovedDiscussion() {
        for (String invalid : List.of(
                COMMENTS.replace("totalCount\":1", "totalCount\":2"),
                COMMENTS.replace("2026", "2025"),
                COMMENTS.replace("\"D\"", "\"other\""),
                COMMENTS.replace("false}}}}", "true}}}}"))) {
            var queries = new GitHubPlanningQueries(
                    (doc, variables) -> JSON.readTree(doc.contains("DiscussionTopics") ? TOPIC : invalid));
            assertThatThrownBy(() -> queries.discussions("org/repo", 7)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void shouldRefuseDuplicateNodesEvenWhenTheTotalMatches() {
        var pages = new ArrayDeque<>(List.of(TOPIC, COMMENTS, REPLIES, REPLIES.replace("true", "false")));
        var queries = new GitHubPlanningQueries((doc, variables) -> JSON.readTree(pages.removeFirst()));
        assertThatThrownBy(() -> queries.discussions("org/repo", 7)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldReadOnlyPublicProjectsAndSelectedWork() {
        var queries = new GitHubPlanningQueries((doc, variables) -> {
            if (doc.contains("OrganizationProjects")) {
                assertThat(doc).doesNotContain("title", "readme", "shortDescription", "creator");
                return JSON.readTree("""
                    {"organization":{"id":"org","projectsV2":{"totalCount":2,"pageInfo":{"hasNextPage":false},
                    "nodes":[{"id":"secret","public":false},{"id":"plan","public":true,
                    "owner":{"id":"org","login":"org"},"updatedAt":"2026-01-01T00:00:00Z"}]}}}
                    """);
            }
            assertThat(variables).containsEntry("id", "plan");
            if (doc.contains("ProjectMembership")) assertThat(variables).containsEntry("details", true);
            return JSON.readTree("""
                    {"node":{"id":"plan","public":true,"owner":{"id":"org","login":"org"},"updatedAt":"2026-01-01T00:00:00Z",
                    "items":{"totalCount":3,"pageInfo":{"hasNextPage":false},"nodes":[
                    {"id":"draft","type":"DRAFT_ISSUE"},{"id":"redacted","type":"REDACTED"},
                    {"id":"other","type":"ISSUE","content":{"id":"foreign"}}]},
                    "fields":{"totalCount":0,"pageInfo":{"hasNextPage":false},"nodes":[]},
                    "statusUpdates":{"totalCount":0,"pageInfo":{"hasNextPage":false},"nodes":[]}}}
                    """);
        });
        var projects = queries.projects("org");
        assertThat(projects.privateCount()).isOne();
        var plans = queries.plans(projects, Set.of("issue"));
        assertThat(plans).hasSize(1);
        assertThat(plans.getFirst().items()).isEmpty();
    }

    @Test
    void shouldReadTheProjectTextOnceAndRejectAChangeOnTheNextPage() {
        var listed = JSON.readTree("""
                {"id":"P","public":true,"updatedAt":"2026-03-04T00:00:00Z","owner":{"id":"O","login":"org"}}
                """);
        var first = """
                {"node":{"id":"P","public":true,"updatedAt":"2026-03-04T00:00:00Z","owner":{"id":"O","login":"org"},
                  "items":{"totalCount":2,"pageInfo":{"hasNextPage":true,"endCursor":"more"},
                  "nodes":[{"id":"M","type":"REDACTED"}]}}}
                """;
        var second = """
                {"node":{"id":"P","public":false,"updatedAt":"2026-03-04T00:00:00Z",
                  "items":{"totalCount":2,"pageInfo":{"hasNextPage":false},"nodes":[{"id":"N","type":"REDACTED"}]}}}
                """;
        var pages = new ArrayDeque<>(List.of(first, second));
        var queries = new GitHubPlanningQueries((doc, variables) -> {
            if (pages.size() == 2) assertThat(variables).containsEntry("details", true);
            else assertThat(variables).containsEntry("after", "more").doesNotContainKey("details");
            return JSON.readTree(pages.removeFirst());
        });
        var projects = new GitHubPlanningQueries.Projects(List.of(listed), 0);
        assertThatThrownBy(() -> queries.plans(projects, Set.of()))
                .isInstanceOf(GitHubPlanningQueries.ProjectUnavailable.class);
        assertThat(pages).isEmpty();
    }

    @Test
    void shouldReadOnlyTheRequestedViewOfAStillPublicProject() {
        var view = """
                {"node":{"id":"P","public":true,"view":{"id":"V","number":3,
                "name":"Ready","layout":"TABLE_LAYOUT","filter":"status:Ready"}}}
                """;
        var pages = new ArrayDeque<>(
                List.of(view, view.replace("true", "false"), view.replace("3", "4"), view.replace("P", "Other")));
        var queries = new GitHubPlanningQueries((doc, variables) -> {
            assertThat(variables).containsEntry("id", "P").containsEntry("number", 3);
            return JSON.readTree(pages.removeFirst());
        });
        assertThat(queries.view("P", 3).orElseThrow().filter()).isEqualTo("status:Ready");
        assertThat(queries.view("P", 3)).isEmpty();
        assertThat(queries.view("P", 3)).isEmpty();
        assertThat(queries.view("P", 3)).isEmpty();
    }

    @Test
    void shouldRejectCredentialsQueriesAndCommentsFromAnotherDiscussionBeforeStorage() {
        String page = "https://github.com/org/repo/discussions/8";
        var row = JSON.createObjectNode().put("number", 8).put("url", page);
        assertThat(GitHubPlanningRepository.page(row, "org/repo/discussions")).isEqualTo(page);
        for (String invalid : List.of(
                page + "?token=secret",
                page.replace("github.com", "user@github.com"),
                page.replace("org/repo", "org/other"),
                page + "1")) {
            row.put("url", invalid);
            assertThatThrownBy(() -> GitHubPlanningRepository.page(row, "org/repo/discussions"))
                    .isInstanceOf(IllegalStateException.class);
            row.put("url", invalid + "#discussioncomment-9");
            assertThatThrownBy(() -> GitHubPlanningRepository.commentLink(row, page))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
