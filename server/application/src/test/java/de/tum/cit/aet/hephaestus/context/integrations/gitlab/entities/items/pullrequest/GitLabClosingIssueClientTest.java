package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.IssueRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.Reviewed;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;

class GitLabClosingIssueClientTest extends BaseUnitTest {
    private static final long PROJECT = 246765;

    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabCalls.Access access = mock(GitLabCalls.Access.class);
    private final GitLabClosingIssueClient client = new GitLabClosingIssueClient(gitlab);
    private final List<List<IssueRef>> pages = new ArrayList<>();
    private RuntimeException missing = new IllegalStateException("unavailable");

    @BeforeEach
    void connect() {
        when(gitlab.ofWorkspace(1)).thenReturn(access);
        // The last argument is the page.
        when(access.read(
                        any(),
                        ArgumentMatchers.<ParameterizedTypeReference<List<IssueRef>>>any(),
                        any(),
                        any(Object[].class)))
                .thenAnswer(call -> {
                    int page = call.<Integer>getArgument(6);
                    if (page > pages.size()) throw missing;
                    return ResponseEntity.ok(pages.get(page - 1));
                });
    }

    @Test
    void shouldGiveEveryIssueAlsoThoseOfOtherProjects() {
        var issues = List.of(new IssueRef(1, PROJECT, 41), new IssueRef(2, 999, 41), new IssueRef(3, PROJECT, 42));
        pages.add(issues);
        assertThat(closing()).containsExactlyInAnyOrderElementsOf(issues);

        pages.set(0, List.of());
        assertThat(closing()).isEmpty();
    }

    @Test
    void shouldFollowThePagesAndGiveNothingWhenOneOfThemIsMissing() {
        pages.add(page(1));
        assertThat(closing()).isNull();

        pages.add(List.of(new IssueRef(101, PROJECT, 101)));
        assertThat(closing()).hasSize(101);

        // A server that ignores the page gives the same issues again.
        pages.set(1, pages.getFirst());
        assertThat(closing()).isNull();
    }

    @Test
    void shouldGiveNothingWhenAnIssueHasNoIdentity() {
        pages.add(List.of(new IssueRef(0, PROJECT, 41)));
        assertThat(closing()).isNull();
    }

    @Test
    void shouldGiveAReviewTheListOnlyForTheHeadAndTheWordsThatItReviews() {
        var reviewed = new Reviewed("a", "Close files", "Closes #41\nand more");
        var issues = List.of(new IssueRef(1, PROJECT, 41));
        pages.add(issues);

        gitLabHas(new Reviewed("a", "Close files", "Closes #41\r\nand more"));
        assertThat(client.closesIssues(1L, PROJECT, 5, reviewed)).isEqualTo(issues);
        gitLabHas(new Reviewed("b", "Close files", "Closes #41\nand more"));
        assertThat(client.closesIssues(1L, PROJECT, 5, reviewed)).isNull();
        gitLabHas(new Reviewed("a", "Close more files", "Closes #41\nand more"));
        assertThat(client.closesIssues(1L, PROJECT, 5, reviewed)).isNull();
        gitLabHas(new Reviewed("a", "Close files", null));
        assertThat(client.closesIssues(1L, PROJECT, 5, reviewed)).isNull();

        // GitLab gives an empty description as null or as no text, and the stored words have no NUL.
        gitLabHas(new Reviewed("a", "Close\0 files", ""));
        assertThat(client.closesIssues(1L, PROJECT, 5, new Reviewed("a", "Close files", null)))
                .isEqualTo(issues);
        gitLabHas(new Reviewed("a", "Close files", null));
        assertThat(client.closesIssues(1L, PROJECT, 5, new Reviewed("a", "Close files", "")))
                .isEqualTo(issues);
    }

    @Test
    void shouldStopOnlyAReviewWhenGitLabLimitsTheReadOrTheConnectionEnded() {
        var reviewed = new Reviewed("a", "Close files", null);
        pages.add(page(1));
        assertThat(client.closesIssues(1L, PROJECT, 5, reviewed)).isNull();

        for (var stop : List.of(
                new ProviderReply.ThrottleException(Instant.parse("2026-06-08T11:20:00Z")),
                new ConnectionEndedException(1))) {
            missing = stop;
            assertThatThrownBy(() -> client.closesIssues(1L, PROJECT, 5, reviewed))
                    .isSameAs(stop);
            assertThat(closing()).isNull();
        }
    }

    private void gitLabHas(Reviewed now) {
        when(access.read(any(), eq(Reviewed.class), any(), any(Object[].class))).thenReturn(ResponseEntity.ok(now));
    }

    private @Nullable List<IssueRef> closing() {
        return client.closesIssues(1L, PROJECT, 5);
    }

    private static List<IssueRef> page(int number) {
        return LongStream.rangeClosed((number - 1) * 100L + 1, number * 100L)
                .mapToObj(id -> new IssueRef(id, PROJECT, (int) id))
                .toList();
    }
}
