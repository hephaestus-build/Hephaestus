package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

/** Review scenarios on real monitored provider work, for readers that check an item's sources. */
@TestComponent
@Transactional
@RequiredArgsConstructor
public class MonitoredPullRequestData {
    private final ConnectionRepository connections;
    private final IdentityProviderRepository providers;
    private final JdbcTemplate jdbc;
    private final ProviderUserRepository users;
    private final IdentityRepository identities;
    private final PullRequestRepository pulls;
    private final ItemRepository itemRows;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtures;

    /**
     * {@code seed} on an open pull request of a repository that its workspace monitors through a GitHub connection,
     * authored by {@code seed}'s account: an item whose sources a standing can check.
     */
    public ReviewIntegrationData.Scenario of(ReviewIntegrationData.Scenario seed) {
        // The seed can have a connection already, and a second one would make each later read of its work ambiguous.
        long workspaceId = seed.workspace().getId();
        var connection = WorkFixtures.inWorkspace(
                workspaceId,
                () -> connections
                        .findActive(workspaceId, IntegrationKind.GITHUB)
                        .orElseGet(() -> connect(workspaceId)));
        return of(seed, IdentityProviderType.GITHUB, "https://github.com", connection.getId());
    }

    private Connection connect(long workspaceId) {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var connection = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(installation, null));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    /** As above, on a merge request that the workspace reads through a GitLab connection. */
    public ReviewIntegrationData.Scenario ofGitLab(ReviewIntegrationData.Scenario seed) {
        String server = "https://gitlab.example.test";
        WorkspaceTestFixtures.connectGitLab(connections, seed.workspace(), server);
        long workspaceId = seed.workspace().getId();
        var connection =
                WorkFixtures.inWorkspace(workspaceId, () -> connections.findByWorkspaceId(workspaceId)).stream()
                        .filter(found -> found.getKind().equals(IntegrationKind.GITLAB))
                        .findFirst()
                        .orElseThrow();
        return of(seed, IdentityProviderType.GITLAB, server, connection.getId());
    }

    private ReviewIntegrationData.Scenario of(
            ReviewIntegrationData.Scenario seed, IdentityProviderType type, String server, long connection) {
        return WorkFixtures.inWorkspace(seed.workspace().getId(), () -> written(seed, type, server, connection));
    }

    private ReviewIntegrationData.Scenario written(
            ReviewIntegrationData.Scenario seed, IdentityProviderType type, String server, long connection) {
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        // A login is unique per provider, and a test that keeps earlier rows may call this more than once.
        var author = users.saveAndFlush(TestUserFactory.createUser(authorId, "author-" + authorId, provider));
        var identity = new Identity();
        identity.setAccount(seed.account());
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(author.getNativeId().toString());
        identities.saveAndFlush(identity);
        return pullRequest(seed, provider, author, connection);
    }

    /** The tool shows each connected repository of the workspace to everybody. */
    public void openToEverybody(ReviewIntegrationData.Scenario scenario) {
        int opened = fixtures.update(
                """
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = ?
                """.formatted(WorkspaceTestFixtures.WITH_CURRENT_ACCESS),
                scenario.workspace().getId());
        if (opened == 0) throw new IllegalStateException("The workspace has no connected repository");
    }

    /** Another pull request through the same repository connection and author. */
    public ReviewIntegrationData.Scenario another(ReviewIntegrationData.Scenario seed) {
        var first = pullOf(seed);
        var place = placeOf(first);
        return pullRequest(
                seed,
                place,
                first.getAuthor(),
                Objects.requireNonNull(fixtures.queryForObject(
                        "SELECT max(number)+1 FROM github.pull_request WHERE repository_id=?",
                        Integer.class,
                        place.id())),
                Objects.requireNonNull(seed.item().getActingConnectionId()));
    }

    /** A pull request of the same author in a repository of its own, through the same connection. */
    public ReviewIntegrationData.Scenario elsewhere(ReviewIntegrationData.Scenario seed) {
        return pullRequest(
                seed,
                providers
                        .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                        .orElseThrow(),
                pullOf(seed).getAuthor(),
                Objects.requireNonNull(seed.item().getActingConnectionId()));
    }

    /** A second connection reads the repository of this work too. The first one stays the acting one. */
    public long alsoThroughAnother(ReviewIntegrationData.Scenario... work) {
        long workspaceId = work[0].workspace().getId();
        long connection = connect(workspaceId).getId();
        var place = placeOf(pullOf(work[0]));
        long root = WorkFixtures.inWorkspace(workspaceId, () -> {
            StoredWorkFixtures.connect(jdbc, workspaceId, connection, place);
            return place.select(workspaceId, connection).itemId();
        });
        for (var one : work)
            WorkFixtures.supply(
                    workspaceId,
                    connection,
                    one.item().getKind(),
                    Objects.requireNonNull(one.item().getNativeId()),
                    root);
        return connection;
    }

    private static Place placeOf(PullRequest pull) {
        var repository = pull.getRepository();
        return new Place(
                true,
                repository.getId(),
                repository.getServerId(),
                repository.getNativeId(),
                repository.getNameWithOwner(),
                repository.getHtmlUrl());
    }

    private PullRequest pullOf(ReviewIntegrationData.Scenario seed) {
        return pulls.findById(Objects.requireNonNull(fixtures.queryForObject(
                        """
                SELECT id FROM github.pull_request WHERE server_id=? AND CAST(native_id AS text)=?
                """, Long.class, seed.item().getServerId(), seed.item().getNativeId())))
                .orElseThrow();
    }

    /** An open pull request or merge request in a place that the workspace takes through the given connection. */
    ReviewIntegrationData.Scenario pullRequest(
            ReviewIntegrationData.Scenario seed,
            IdentityProvider provider,
            @Nullable ProviderUser author,
            long connectionId) {
        long workspaceId = seed.workspace().getId();
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var place = StoredWorkFixtures.place(
                jdbc, provider, seed.workspace().getAccountLogin() + "/standing-" + nativeId, nativeId, "PUBLIC");
        return WorkFixtures.inWorkspace(workspaceId, () -> {
            StoredWorkFixtures.connect(jdbc, workspaceId, connectionId, place);
            return pullRequest(seed, place, author, 1, connectionId);
        });
    }

    private ReviewIntegrationData.Scenario pullRequest(
            ReviewIntegrationData.Scenario seed,
            Place place,
            @Nullable ProviderUser author,
            int number,
            long connectionId) {
        return WorkFixtures.inWorkspace(
                seed.workspace().getId(), () -> written(seed, place, author, number, connectionId));
    }

    private ReviewIntegrationData.Scenario written(
            ReviewIntegrationData.Scenario seed,
            Place place,
            @Nullable ProviderUser author,
            int number,
            long connectionId) {
        var work = StoredWorkFixtures.work(jdbc, place, true, number, "Standing work", "A monitored change.");
        if (place.gitHub()) StoredWorkFixtures.change(jdbc, work, Map.of("node_id", "PR_" + work.nativeId()));
        if (author != null)
            jdbc.update("UPDATE " + work.table() + " SET author_id = ? WHERE id = ?", author.getId(), work.id());
        var item = work.select(seed.workspace().getId(), connectionId);
        return new ReviewIntegrationData.Scenario(
                seed.workspace(),
                seed.account(),
                seed.practice(),
                WorkFixtures.item(itemRows, item).orElseThrow());
    }
}
