package de.tum.cit.aet.hephaestus.work.scm.github.common.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabel;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepositoryPagesTest extends BaseUnitTest {
    private final Connection.Grant grant =
            new Connection.Grant(new Connection(42L, 7L, IntegrationKind.GITHUB.path(), null), 1L, 2L);
    private final AtomicInteger selections = new AtomicInteger();
    private final ArrayDeque<GitHubContent.Answer> answers = new ArrayDeque<>();

    private GitHubRepositoryPages.Listing<GHLabel> read() {
        var sources = mock(RepositorySources.class);
        when(sources.source(42L, RepositorySources.Use.REQUEST)).thenAnswer(call -> {
            assertThat(selections.incrementAndGet()).isOne();
            return Optional.of(new RepositorySources.Source(grant));
        });
        var pages = new GitHubRepositoryPages(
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
        return pages.list(42L, repo, "GetRepositoryLabels", "labels", new GitHubContent.Page(100, false), GHLabel.class)
                .orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"labels", "milestones"})
    void shouldDiscardThePrefixAndKeepTheFinalThrottlePath(String field) {
        var times = new ArrayDeque<Instant>();
        var sources = mock(RepositorySources.class);
        when(sources.source(42L, RepositorySources.Use.REQUEST)).thenAnswer(call -> {
            times.add(Instant.now());
            return Optional.of(new RepositorySources.Source(grant));
        });
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var pages = new GitHubRepositoryPages(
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
        var listing = pages.list(42L, repo, "Read", field, new GitHubContent.Page(100, false), GHLabel.class);
        assertThat(times).hasSize(3);
        assertThat(listing).isEmpty();
        verify(coordinator).handleFinalGraphQlFailure(any(), eq(field), eq("repositoryId"), isNull(), any());
    }

    @Test
    void shouldTakeTheObservationAfterSelectionAndBeforeTheFirstRequest() {
        var times = new ArrayDeque<Instant>();
        var sources = mock(RepositorySources.class);
        when(sources.source(42L, RepositorySources.Use.REQUEST)).thenAnswer(call -> {
            times.add(Instant.now());
            return Optional.of(new RepositorySources.Source(grant));
        });
        var pages = new GitHubRepositoryPages(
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
        var listing = pages.list(42L, repo, "Read", "labels", new GitHubContent.Page(100, false), GHLabel.class);
        assertThat(listing.orElseThrow().observedAt()).isBetween(times.remove(), times.remove());
    }

    @Test
    void shouldSignalADecodeFailureAndReturnNoList() {
        var sources = mock(RepositorySources.class);
        when(sources.source(42L, RepositorySources.Use.REQUEST))
                .thenReturn(Optional.of(new RepositorySources.Source(grant)));
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        var pages = new GitHubRepositoryPages(
                sources,
                (g, n, a, w) -> new GitHubContent.Data("{", List.of()),
                new GitHubGraphQlConfig(GitHubGraphQlTestMapper.create()),
                coordinator);
        var repo = new Repository();
        repo.setNameWithOwner("org/repo");
        repo.setNativeId(1234L);
        assertThat(pages.list(42L, repo, "Read", "labels", new GitHubContent.Page(100, false), GHLabel.class))
                .isEmpty();
        verify(coordinator).handleFinalGraphQlFailure(any(), eq("labels"), eq("repositoryId"), isNull(), any());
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

        assertThat(read().complete()).isEqualTo(end.equals("complete"));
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
