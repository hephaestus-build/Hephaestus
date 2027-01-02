package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A preview comes from one connection that gives the reader the work by itself, on the stored rows of both tools. */
@Tag("integration")
class ItemPreviewAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String DAY = "2026-12-22T09:00:00Z";

    @Autowired
    private ScmItemReferences references;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @ParameterizedTest
    @EnumSource(Tool.class)
    void shouldNameTheConnectionThatStillGivesTheWorkAndNothingWhenNoneDoes(Tool tool) {
        var work = readThroughTwoConnections(tool);
        long shown = previewed(work);
        assertThat(shown).isIn(work.first(), work.second());
        work.lose(shown);
        long other = work.other(shown);
        assertThat(previewed(work)).isEqualTo(other);

        work.lose(other);
        assertNothingShown(work);
    }

    @ParameterizedTest
    @EnumSource(Tool.class)
    void shouldShowTheWorkAgainOnlyOnceTheToolNamedTheReaderToTheNewAccess(Tool tool) {
        var work = readThroughTwoConnections(tool);
        long ended = work.second();
        work.lose(work.first());
        assertThat(previewed(work)).isEqualTo(ended);

        reach(work, ended, ConnectionState.DISCONNECTED);
        assertNothingShown(work);

        reach(work, ended, ConnectionState.ACTIVE);
        assertNothingShown(work);

        work.rows().listAgain(tool, work.space(), ended, work.repository());
        assertThat(previewed(work)).isEqualTo(ended);
    }

    /** Both connections are active and each gives the reader the work by itself. */
    private Work readThroughTwoConnections(Tool tool) {
        boolean gitHub = tool == Tool.GITHUB;
        var rows = new ToolRows(fixtureRows);
        var provider = gitHub ? ensureGitHubProvider() : ensureGitLabProvider();
        long server = Objects.requireNonNull(provider.getId());
        var reader = userRepository.save(TestUserFactory.createUser(740_001L, "preview-reader", provider));
        var workspace = createWorkspace(
                "work-previews", "Work previews", "work-previews", AccountType.ORG, persistUser("previews-owner"));
        ensureMembership(workspace, reader, WorkspaceRole.MEMBER);
        long account = signedIn(accountId(reader));
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        long first = WorkspaceTestFixtures.sourceId(space);
        var connection = gitHub
                ? new Connection(space, IntegrationKind.GITHUB, new GitHubAppConfig(space + 700_000, null))
                : new Connection(space, IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 43L, null));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(43L, AccountType.ORG, "previews", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long second =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        long repository = gitHub
                ? rows.gitHubRepository(server, "previews/app")
                : rows.gitLabProject(server, rows.gitLabRootGroup(space, first, server, "previews"), "previews/app");
        for (long one : List.of(first, second)) rows.connect(tool, space, one, repository, reader);
        long change = gitHub
                ? rows.gitHubPullRequest(repository, 1, "Close files", reader, DAY)
                : rows.gitLabMergeRequest(repository, 1, "Close files", reader, DAY);
        var root = StoredWorkFixtures.selectPlace(space, first, repository);
        var item = StoredWorkFixtures.selectWork(space, first, root.itemId(), change);
        StoredWorkFixtures.selectPlace(space, second, repository);
        StoredWorkFixtures.selectWork(space, second, root.itemId(), change);

        return new Work(tool, rows, space, first, second, repository, reader, account, item);
    }

    private record Work(
            Tool tool,
            ToolRows rows,
            long space,
            long first,
            long second,
            long repository,
            ProviderUser reader,
            long account,
            ItemRef item) {
        void lose(long connection) {
            rows.lose(tool, space, connection, repository, reader);
        }

        long other(long connection) {
            return connection == first ? second : first;
        }
    }

    private void reach(Work work, long id, ConnectionState state) {
        var connection = connections.findByIdAndWorkspaceId(id, work.space()).orElseThrow();
        ConnectionFixtures.reachState(connection, state);
        connections.saveAndFlush(connection);
    }

    /** A reader asks in a request, which runs in the workspace. */
    private ScmItemReferences asRequest() {
        return fixtureSql.asWorkspaceCaller(references);
    }

    private void assertNothingShown(Work work) {
        assertThat(asRequest().preview(work.space(), work.account(), List.of(work.item())))
                .isEmpty();
        assertThat(asRequest().references(work.space(), work.account(), List.of(work.item())))
                .isEmpty();
    }

    /** The connection that the preview names. */
    private long previewed(Work work) {
        var preview = asRequest()
                .preview(work.space(), work.account(), List.of(work.item()))
                .get(work.item().itemId());
        var shown = (ProviderReference.Visible) Objects.requireNonNull(preview).reference();
        assertThat(shown.title()).isEqualTo("Close files");
        return Long.parseLong(shown.origin().sourceKey());
    }

    /** An account from an import opens nothing until its person signs in. */
    private long signedIn(long imported) {
        var account = accountRepository.findById(imported).orElseThrow();
        account.claim();
        return Objects.requireNonNull(accountRepository.saveAndFlush(account).getId());
    }
}
