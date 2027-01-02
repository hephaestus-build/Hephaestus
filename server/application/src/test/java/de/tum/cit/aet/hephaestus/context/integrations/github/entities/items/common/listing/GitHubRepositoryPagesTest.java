package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Data;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Gap;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Wait;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestMapper;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepositoryPagesTest extends BaseUnitTest {
    private final Connection.Grant grant =
            new Connection.Grant(new Connection(42L, 7L, IntegrationKind.GITHUB.path(), null), 1L, 2L);
    private final List<String> asked = new ArrayList<>();
    private final ArrayDeque<Answer> answers = new ArrayDeque<>();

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

    private static Repository repository() {
        var repository = new Repository();
        repository.setNameWithOwner("org/repo");
        repository.setNativeId(1234L);
        return repository;
    }

    private static GHLabel label(String name) {
        var label = new GHLabel();
        label.setName(name);
        return label;
    }

    private ListRead<GHLabel> read(GitHubReads reads) {
        return reads.repositoryList(
                grant, repository(), "GetRepositoryLabels", "labels", new Page(100, false), GHLabel.class);
    }

    /** Answers the scripted pages in order, and fails the test if one more is asked for. */
    private GitHubReads scripted() {
        return GitHubRepositoryPagesFixture.reads((source, document, arguments, waiter) -> {
            asked.add(Objects.requireNonNullElse(arguments.text().get("after"), "first"));
            return answers.remove();
        });
    }

    /** Asks for each page again after an error that can pass. */
    private static GitHubReads patient(GitHubContent content) {
        var coordinator = mock(GitHubGraphQlSyncCoordinator.class);
        lenient().when(coordinator.handleGraphQlClassification(any())).thenReturn(true);
        return GitHubRepositoryPagesFixture.reads(content, coordinator);
    }

    private static Data page(long id, String nodes, String info) {
        return new Data("""
                {"repository":{"databaseId":%d,"labels":{"nodes":[%s],"totalCount":2,"pageInfo":%s}}}
                """.formatted(id, nodes, info), List.of());
    }

    private static Data first() {
        return page(1234L, "{\"name\":\"first\"}", "{\"hasNextPage\":true,\"endCursor\":\"next\"}");
    }

    private static Data last() {
        return page(1234L, "{\"name\":\"last\"}", "{\"hasNextPage\":false}");
    }

    private static void assertIncomplete(ListRead<GHLabel> read, Stop stop, String... names) {
        assertThat(read).isInstanceOf(Incomplete.class);
        var incomplete = (Incomplete<GHLabel>) read;
        assertThat(incomplete.stop()).isEqualTo(stop);
        assertThat(incomplete.soFar()).extracting(GHLabel::getName).containsExactly(names);
    }

    @Test
    void shouldGiveTheWholeListWhenGitHubStatesItsEnd() {
        answers.add(first());
        answers.add(last());

        assertThat(read(scripted())).isEqualTo(new Whole<>(List.of(label("first"), label("last"))));
        assertThat(asked).containsExactly("first", "next");
    }

    /** Each of these answers could hide a page, so none may let a caller remove what it does not name. */
    @ParameterizedTest
    @CsvSource({
        "newOwner,OTHER_RESOURCE",
        "newOwnerWithoutList,OTHER_RESOURCE",
        "noList,UNREADABLE",
        "noEnd,UNREADABLE",
        "noCursor,UNREADABLE",
        "sameCursor,UNREADABLE",
        "noJson,UNREADABLE",
        "noOwner,NOT_VISIBLE",
        "refusedOwner,NOT_VISIBLE",
        "refusedList,FAILED",
        "errorOnList,UNREADABLE",
        "errorOnOwner,UNREADABLE",
        "limit,RATE_LIMITED",
        "unavailable,FAILED"
    })
    void shouldSayWhyAListIsNotWhole(String answer, Stop stop) {
        answers.add(first());
        answers.add(
                switch (answer) {
                    case "newOwner" -> page(4321L, "", "{\"hasNextPage\":false}");
                    case "newOwnerWithoutList" ->
                        new Data("{\"repository\":{\"databaseId\":4321,\"labels\":null}}", List.of());
                    case "noList" -> new Data("{\"repository\":{\"databaseId\":1234,\"labels\":null}}", List.of());
                    case "noEnd" -> page(1234L, "", "{}");
                    case "noCursor" -> page(1234L, "", "{\"hasNextPage\":true}");
                    case "sameCursor" -> page(1234L, "", "{\"hasNextPage\":true,\"endCursor\":\"next\"}");
                    case "noJson" -> new Data("{", List.of());
                    case "noOwner" -> new Data("{\"repository\":null}", List.of());
                    case "refusedOwner" -> new Failed(Failure.NOT_FOUND, "repository");
                    case "refusedList" ->
                        new Data(
                                "{\"repository\":{\"databaseId\":1234,\"labels\":null}}",
                                List.of(new Gap("repository.labels", Failure.FORBIDDEN)));
                    case "errorOnList" ->
                        new Data(last().text(), List.of(new Gap("repository.labels", Failure.FORBIDDEN)));
                    case "errorOnOwner" -> new Data(last().text(), List.of(new Gap("repository", Failure.INVALID)));
                    case "limit" -> new Failed(new Wait(Instant.now().plusSeconds(301)));
                    default -> new Failed(Failure.UNAVAILABLE);
                });

        assertIncomplete(read(scripted()), stop, "first");
        assertThat(answers).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"emptyEntry", "hiddenField"})
    void shouldReadOnButNotCallTheListWholeWhenGitHubHidesAnEntry(String kind) {
        answers.add(
                kind.equals("emptyEntry")
                        ? page(1234L, "null", "{\"hasNextPage\":true,\"endCursor\":\"next\"}")
                        : new Data(
                                first().text(),
                                List.of(new Gap("repository.labels.nodes[0].color", Failure.FORBIDDEN))));
        answers.add(last());

        var read = read(scripted());

        if (kind.equals("emptyEntry")) assertIncomplete(read, Stop.HIDDEN_ENTRY, "last");
        else assertIncomplete(read, Stop.HIDDEN_ENTRY, "first", "last");
        assertThat(asked).containsExactly("first", "next");
    }

    @Test
    void shouldNotCallACountedListWholeWhenEntriesAreMissing() {
        var query = ListQuery.nodes("GetRepositoryLabels", "repository.labels", GHLabel.class);
        var arguments = new Arguments(Map.of(), Map.of(), null);
        answers.add(last());
        assertIncomplete(scripted().list(grant, query.allCounted(), arguments), Stop.UNREADABLE, "last");

        answers.add(last());
        assertThat(scripted().list(grant, query, arguments)).isInstanceOf(Whole.class);
    }

    @Test
    void shouldAskAgainOnlyForThePageThatFailed() {
        answers.add(first());
        answers.add(new Failed(Failure.RETRYABLE));
        answers.add(last());

        var read = read(patient((source, document, arguments, waiter) -> {
            asked.add(Objects.requireNonNullElse(arguments.text().get("after"), "first"));
            return answers.remove();
        }));

        assertThat(read).isInstanceOf(Whole.class);
        assertThat(asked).containsExactly("first", "next", "next");
    }

    /** The client has already waited and asked again, so another request would only cost the limit. */
    @Test
    void shouldAskOnceForAListOfARepositoryWhenGitHubLimitsIt() {
        var requests = new AtomicInteger();
        var reads = patient((source, document, arguments, waiter) -> {
            requests.incrementAndGet();
            return new Failed(new Wait(Instant.now().plusSeconds(1)));
        });

        assertIncomplete(read(reads), Stop.RATE_LIMITED);
        assertThat(requests.get()).isOne();
    }

    /** The delivery comes back later, and a wait here would hold the inbox. */
    @Test
    void shouldNotWaitForANewLimitWhenTheInboxReads() {
        var requests = new AtomicInteger();
        var reads = patient((source, document, arguments, waiter) -> {
            requests.incrementAndGet();
            return new Failed(new Wait(Instant.now().plusSeconds(301)));
        });

        var read = reads.list(
                grant,
                ListQuery.nodes("Read", "repository.labels", GHLabel.class).waitedForBy(Waiter.INBOX),
                new Arguments(Map.of(), Map.of(), null));

        assertIncomplete(read, Stop.RATE_LIMITED);
        assertThat(requests.get()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"end", "more", "repeat"})
    void shouldNotTakeMoreRequestsThanTheLimit(String last) {
        var requests = new AtomicInteger();
        var reads = patient((source, document, arguments, waiter) -> {
            int request = requests.incrementAndGet();
            if (last.equals("repeat") && request > 1) return new Failed(Failure.RETRYABLE);
            boolean more = request < MAX_PAGINATION_PAGES || last.equals("more");
            return page(1234L, "", "{\"hasNextPage\":%b,\"endCursor\":\"page-%d\"}".formatted(more, request));
        });

        var read = read(reads);

        assertThat(requests.get()).isEqualTo(MAX_PAGINATION_PAGES);
        if (last.equals("end")) assertThat(read).isInstanceOf(Whole.class);
        else assertIncomplete(read, Stop.UNREADABLE);
    }

    @Test
    void shouldGiveEachPageWithItsOwnGrantAndStopWhenTheReaderStops() {
        answers.add(first());
        var seen = new ArrayList<Connection.Grant>();

        var stop = scripted()
                .pages(
                        grant,
                        ListQuery.nodes("Read", "repository.labels", GHLabel.class),
                        new Arguments(Map.of(), Map.of(), null),
                        page -> {
                            seen.add(page.grant());
                            return Stop.CANCELLED;
                        });

        assertThat(stop).isEqualTo(Stop.CANCELLED);
        assertThat(seen).containsExactly(grant);
        assertThat(asked).containsExactly("first");
    }

    @Test
    void shouldContinueAListWhoseFirstPageCameWithAnotherAnswer() {
        var query = ListQuery.nodes("Read", "repository.labels", GHLabel.class);
        var arguments = new Arguments(Map.of(), Map.of(), null);
        var more =
                GHPageInfo.builder().setHasNextPage(true).setEndCursor("next").build();
        var end = GHPageInfo.builder().setHasNextPage(false).build();
        var embedded = Arrays.<@Nullable GHLabel>asList(label("embedded"), null);
        answers.add(last());

        assertIncomplete(
                scripted().rest(grant, query, arguments, embedded, true, more), Stop.HIDDEN_ENTRY, "embedded", "last");
        assertThat(asked).containsExactly("next");
        assertThat(scripted().rest(grant, query, arguments, List.of(new GHLabel()), true, end))
                .isInstanceOf(Whole.class);
        assertIncomplete(scripted().rest(grant, query, arguments, List.of(), false, end), Stop.UNREADABLE);
    }

    @Test
    void shouldNotAskForAPageWhenAlreadyInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertIncomplete(read(scripted()), Stop.CANCELLED);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(asked).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "refused", "ended"})
    void shouldEndTheSyncWhenTheConnectionIsGone(String gone) {
        answers.add(first());
        answers.add(new Failed(
                switch (gone) {
                    case "missing" -> new GitHubContent.Missing(7L);
                    case "refused" -> new GitHubContent.Refused(7L);
                    default -> Failure.ENDED;
                }));

        assertThatThrownBy(() -> read(scripted()))
                .isInstanceOf(
                        switch (gone) {
                            case "missing" -> InstallationNotFoundException.class;
                            case "refused" -> InstallationRefusedException.class;
                            default -> ConnectionEndedException.class;
                        });
    }
}
