package de.tum.cit.aet.hephaestus.work.integrations.github.common.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Coverage;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepositoryPagesTest extends BaseUnitTest {
    private final Connection.Grant grant =
            new Connection.Grant(new Connection(42L, 7L, IntegrationKind.GITHUB.path(), null), 1L, 2L);
    private final AtomicInteger selections = new AtomicInteger();
    private final ArrayDeque<GitHubContent.Answer> answers = new ArrayDeque<>();

    @Test
    void shouldStayOnTheBoundInstallationWhenAnotherCanReadTheSameList() {
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(42L, 7L)).thenReturn(Optional.of(grant));
        var reads = new GitHubReads(
                sources,
                mock(GitHubContent.class),
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                mock(GitHubGraphQlSyncCoordinator.class));
        assertThat(WorkReadTarget.withConnection(42L, 7L, () -> reads.find(42L)))
                .contains(grant);
        assertThat(WorkReadTarget.withConnection(42L, 8L, () -> reads.find(42L)))
                .isEmpty();
    }

    private Optional<GitHubReads.Listing<GHLabel>> read() {
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(42L)).thenAnswer(call -> {
            assertThat(selections.incrementAndGet()).isOne();
            return Optional.of(grant);
        });
        var pages = new GitHubReads(
                sources,
                (selected, document, arguments, waiter) -> {
                    assertThat(selected).isSameAs(grant);
                    assertThat(document).isEqualTo("GetRepositoryLabels");
                    assertThat(arguments.text().get("after")).isEqualTo(answers.size() == 2 ? null : "next");
                    return answers.remove();
                },
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                mock(GitHubGraphQlSyncCoordinator.class));
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);
        return pages.completeRepositoryList(
                42L, repo, "GetRepositoryLabels", "labels", new GitHubContent.Page(100, false), GHLabel.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"labels", "milestones"})
    void shouldDiscardThePrefixAndKeepTheFinalThrottlePath(String field) {
        var times = new ArrayDeque<Instant>();
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(42L)).thenAnswer(call -> {
            times.add(Instant.now());
            return Optional.of(grant);
        });
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var pages = new GitHubReads(
                sources,
                (selected, document, arguments, waiter) -> {
                    times.add(Instant.now());
                    if (times.size() == 2) {
                        var first = page(1234L, "{\"hasNextPage\":true,\"endCursor\":\"next\"}");
                        return new GitHubContent.Data(first.text().replace("labels", field), List.of());
                    }
                    return new GitHubContent.Failed(
                            new GitHubContent.Wait(Instant.now().plusSeconds(301)));
                },
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                coordinator);
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);
        var listing = pages.completeRepositoryList(
                42L, repo, "Read", field, new GitHubContent.Page(100, false), GHLabel.class);
        assertThat(times).hasSize(3);
        assertThat(listing).isEmpty();
        verify(coordinator)
                .handleFinalGraphQlFailure(any(), eq("repository." + field), eq("workspaceId"), eq(42L), any());
    }

    @Test
    void shouldTakeTheObservationAfterSelectionAndBeforeTheFirstRequest() {
        var times = new ArrayDeque<Instant>();
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(42L)).thenAnswer(call -> {
            times.add(Instant.now());
            return Optional.of(grant);
        });
        var pages = new GitHubReads(
                sources,
                (selected, document, arguments, waiter) -> {
                    times.add(Instant.now());
                    return page(1234L, "{\"hasNextPage\":false}");
                },
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                mock(GitHubGraphQlSyncCoordinator.class));
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);
        var listing = pages.completeRepositoryList(
                42L, repo, "Read", "labels", new GitHubContent.Page(100, false), GHLabel.class);
        assertThat(listing.orElseThrow().observedAt()).isBetween(times.remove(), times.remove());
    }

    @Test
    void shouldSignalADecodeFailureAndReturnNoList() {
        var sources = mock(RepositorySources.class);
        when(sources.requestGrant(42L)).thenReturn(Optional.of(grant));
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var pages = new GitHubReads(
                sources,
                (g, n, a, w) -> new GitHubContent.Data("{", List.of()),
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                coordinator);
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);
        assertThat(pages.completeRepositoryList(
                        42L, repo, "Read", "labels", new GitHubContent.Page(100, false), GHLabel.class))
                .isEmpty();
        verify(coordinator)
                .handleFinalGraphQlFailure(any(), eq("repository.labels"), eq("workspaceId"), eq(42L), any());
    }

    @ParameterizedTest
    @EnumSource(Coverage.class)
    void shouldRepeatOnlyTheFailedRequestAtTheSameCursor(Coverage coverage) {
        var content = mock(GitHubContent.class);
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var pages = new GitHubReads(
                mock(RepositorySources.class),
                content,
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                coordinator);
        var args = new GitHubContent.Arguments(Map.of("after", "next"), Map.of(), null);
        when(content.read(grant, "Read", args, GitHubContent.Waiter.SYNC))
                .thenReturn(
                        new GitHubContent.Failed(GitHubContent.Failure.RETRYABLE),
                        page(1234L, "{\"hasNextPage\":false}"));
        when(coordinator.handleGraphQlClassification(any())).thenReturn(true);

        var result = pages.collect(
                grant,
                new Query<>("Read", GitHubContent.Waiter.SYNC, "repository.labels", GHLabel.class),
                args,
                coverage,
                1234L);

        assertThat(result.complete()).isTrue();
        verify(content, times(2)).read(grant, "Read", args, GitHubContent.Waiter.SYNC);
        verify(coordinator).handleGraphQlClassification(any());
    }

    @ParameterizedTest
    @EnumSource(Coverage.class)
    void shouldKeepOnlyAnAllowedPrefixWithoutRepeatingTheFailedRequest(Coverage coverage) {
        var requests = new ArrayDeque<String>();
        var pages = GitHubRepositoryPagesFixture.reads((source, document, arguments, waiter) -> {
            assertThat(source).isSameAs(grant);
            requests.add(Objects.requireNonNull(arguments.text().get("after")));
            if (requests.size() == 1) return new GitHubContent.Data("""
                    {"owner":{"items":{"nodes":[{"name":"first"}],"pageInfo":{"hasNextPage":true,"endCursor":"second"}}}}
                    """, List.of());
            return new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE);
        });
        var args = new GitHubContent.Arguments(Map.of("after", "first"), Map.of(), null);
        var result = pages.collect(
                grant,
                new Query<>("Read", GitHubContent.Waiter.SYNC, "owner.items", GHLabel.class),
                args,
                coverage,
                null);

        assertThat(requests).containsExactly("first", "second");
        assertThat(result.complete()).isFalse();
        assertThat(result.nodes()).hasSize(coverage == Coverage.KEEP_PARTIAL ? 1 : 0);
    }

    @ParameterizedTest
    @EnumSource(Coverage.class)
    void shouldRequireAnExplicitChoiceForAnUnansweredChild(Coverage coverage) {
        var requests = new AtomicInteger();
        var pages = GitHubRepositoryPagesFixture.reads((source, document, arguments, waiter) -> {
            requests.incrementAndGet();
            return new GitHubContent.Data(
                    """
                    {"owner":{"items":{"nodes":[{"name":"shown"}],"pageInfo":{"hasNextPage":false}}}}
                    """, List.of(new GitHubContent.Gap("owner.items.nodes[0].color", GitHubContent.Failure.FORBIDDEN)));
        });
        var args = new GitHubContent.Arguments(Map.of(), Map.of(), null);
        var result = pages.collect(
                grant,
                new Query<>("Read", GitHubContent.Waiter.SYNC, "owner.items", GHLabel.class),
                args,
                coverage,
                null);

        assertThat(requests.get()).isOne();
        assertThat(result.complete()).isEqualTo(coverage == Coverage.KEEP_PARTIAL);
        assertThat(result.nodes()).hasSize(coverage == Coverage.KEEP_PARTIAL ? 1 : 0);
    }

    @ParameterizedTest
    @CsvSource({
        "labels,1000,end",
        "labels,1000,more",
        "labels,1000,retry",
        "milestones,999,end",
        "milestones,999,more",
        "milestones,999,retry"
    })
    void shouldAllowRemovalOnlyWhenTheLastPermittedRequestEndsTheList(String field, int limit, String last) {
        var requests = new AtomicInteger();
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        if (last.equals("retry"))
            when(coordinator.handleGraphQlClassification(any())).thenReturn(true);
        var reads = GitHubRepositoryPagesFixture.reads(
                (source, document, args, waiter) -> {
                    int page = requests.incrementAndGet();
                    if (page == limit && last.equals("retry"))
                        return new GitHubContent.Failed(GitHubContent.Failure.RETRYABLE);
                    boolean more = page < limit || last.equals("more");
                    return new GitHubContent.Data("""
                    {"repository":{"databaseId":1234,"%s":{"nodes":[{"name":"item-%d"}],
                    "pageInfo":{"hasNextPage":%b,"endCursor":"page-%d"}}}}
                    """.formatted(field, page, more, page), List.of());
                },
                coordinator);
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);

        var listing = reads.completeRepositoryList(
                42L, repo, "Read", field, new GitHubContent.Page(100, false), GHLabel.class);

        assertThat(requests.get()).isEqualTo(limit);
        if (last.equals("end")) {
            assertThat(listing.orElseThrow().nodes())
                    .extracting(GHLabel::getName)
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, limit)
                            .mapToObj(i -> "item-" + i)
                            .toList());
        } else {
            assertThat(listing).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "repository.pullRequest.comments,end",
        "repository.pullRequest.comments,more",
        "repository.pullRequest.comments,retry",
        "node.closingIssuesReferences,end",
        "node.closingIssuesReferences,more",
        "node.closingIssuesReferences,retry"
    })
    void shouldCountTheEmbeddedPageAndEveryRetryAgainstTheLimit(String field, String last) {
        var requests = new AtomicInteger();
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        if (last.equals("retry"))
            when(coordinator.handleGraphQlClassification(any())).thenReturn(true);
        boolean comments = field.endsWith(".comments");
        var reads = GitHubRepositoryPagesFixture.reads(
                (source, document, args, waiter) -> {
                    int page = requests.incrementAndGet();
                    if (page == 999 && last.equals("retry"))
                        return new GitHubContent.Failed(GitHubContent.Failure.RETRYABLE);
                    var list = """
                    {"nodes":[{"name":"item"}],"pageInfo":{"hasNextPage":%b,"endCursor":"page-%d"}}
                    """.formatted(page < 999 || last.equals("more"), page);
                    return new GitHubContent.Data(
                            comments
                                    ? "{\"repository\":{\"pullRequest\":{\"comments\":" + list + "}}}"
                                    : "{\"node\":{\"closingIssuesReferences\":" + list + "}}",
                            List.of());
                },
                coordinator);
        var args = new GitHubContent.Arguments(Map.of("after", "embedded"), Map.of(), null);
        var result = reads.collect(
                grant,
                new Query<>("Read", GitHubContent.Waiter.SYNC, field, GHLabel.class),
                args,
                comments ? Coverage.KEEP_PARTIAL : Coverage.REQUIRE_COMPLETE,
                null);

        assertThat(requests.get()).isEqualTo(999);
        assertThat(result.complete()).isEqualTo(last.equals("end"));
        if (comments) assertThat(result.nodes()).hasSize(last.equals("retry") ? 998 : 999);
        else assertThat(result.nodes()).hasSize(last.equals("end") ? 999 : 0);
    }

    @Test
    void shouldNeverCompleteAStrictListWhenItsParentDisappears() {
        var content = mock(GitHubContent.class);
        var reads = GitHubRepositoryPagesFixture.reads(content);
        var args = new GitHubContent.Arguments(Map.of(), Map.of(), null);
        when(content.read(grant, "Read", args, GitHubContent.Waiter.SYNC))
                .thenReturn(new GitHubContent.Failed(GitHubContent.Failure.NOT_FOUND, "repository.issue"));

        var result = reads.collect(
                grant,
                new Query<>("Read", GitHubContent.Waiter.SYNC, "repository.issue.comments", GHLabel.class),
                args,
                Coverage.REQUIRE_COMPLETE,
                null);

        assertThat(result.complete()).isFalse();
        verify(content).read(grant, "Read", args, GitHubContent.Waiter.SYNC);
    }

    @Test
    void shouldNotAskForAPageWhenAlreadyInterrupted() {
        var content = mock(GitHubContent.class);
        var reads = GitHubRepositoryPagesFixture.reads(content);
        Thread.currentThread().interrupt();
        try {
            var result = reads.collect(
                    grant,
                    new Query<>("Read", GitHubContent.Waiter.SYNC, "repository.labels", GHLabel.class),
                    new GitHubContent.Arguments(Map.of(), Map.of(), null),
                    Coverage.REQUIRE_COMPLETE,
                    1234L);
            assertThat(result.complete()).isFalse();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verifyNoInteractions(content);
    }

    @Test
    void shouldStopAtANullConnectionWithoutReadingAnotherPage() {
        answers.add(page(1234L, "{\"hasNextPage\":true,\"endCursor\":\"next\"}"));
        answers.add(new GitHubContent.Data("""
                {"repository":{"databaseId":1234,"labels":null}}
                """, List.of()));
        assertThat(read()).isEmpty();
        assertThat(answers).isEmpty();
    }

    private static GitHubContent.Data page(long id, String info) {
        return new GitHubContent.Data("""
                {"repository":{"databaseId":%d,"labels":{"nodes":[],"totalCount":0,"pageInfo":%s}}}
                """.formatted(id, info), List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"complete", "newOwner", "missingEnd", "missingCursor", "repeat", "gap"})
    void shouldRequireTheSameRepositoryAndAnExplicitEndOnTheLastPage(String end) {
        var next = page(1234L, "{\"hasNextPage\":true,\"endCursor\":\"next\"}");
        var last = page(1234L, "{\"hasNextPage\":false}");
        answers.add(next);
        answers.add(
                switch (end) {
                    case "newOwner" -> page(4321L, "{\"hasNextPage\":false}");
                    case "missingEnd" -> page(1234L, "{}");
                    case "missingCursor" -> page(1234L, "{\"hasNextPage\":true}");
                    case "repeat" -> next;
                    case "gap" ->
                        new GitHubContent.Data(
                                last.text(),
                                List.of(new GitHubContent.Gap("repository.labels", GitHubContent.Failure.FORBIDDEN)));
                    default -> last;
                });

        assertThat(read().isPresent()).isEqualTo(end.equals("complete"));
        assertThat(answers).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "refused", "ended"})
    void shouldStopInsteadOfReturningAPartialList(String stop) {
        answers.add(page(1234L, "{\"hasNextPage\":true,\"endCursor\":\"next\"}"));
        answers.add(new GitHubContent.Failed(
                switch (stop) {
                    case "missing" -> new GitHubContent.Missing(7L);
                    case "refused" -> new GitHubContent.Refused(7L);
                    default -> GitHubContent.Failure.ENDED;
                }));

        assertThatThrownBy(this::read)
                .isInstanceOf(
                        switch (stop) {
                            case "missing" -> InstallationNotFoundException.class;
                            case "refused" -> InstallationRefusedException.class;
                            default -> ConnectionEndedException.class;
                        });
    }
}
