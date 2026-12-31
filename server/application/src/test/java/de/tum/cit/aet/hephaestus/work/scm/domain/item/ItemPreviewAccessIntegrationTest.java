package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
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
    private ItemIndexService index;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(Tool.class)
    void shouldNameTheConnectionThatStillGivesTheWorkAndNothingWhenNoneDoes(Tool tool) {
        boolean gitHub = tool == Tool.GITHUB;
        var rows = new ToolRows(jdbc);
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
        var imported = new ItemRegistration(space, ScmItemEvents.REPOSITORY, repository, null);
        for (long one : List.of(first, second)) {
            rows.connect(tool, space, one, repository, reader);
            index.importRoot(imported, one);
        }
        long change = gitHub
                ? rows.gitHubPullRequest(repository, 1, "Close files", reader, DAY)
                : rows.gitLabMergeRequest(repository, 1, "Close files", reader, DAY);
        var item = index.upsert(new ItemRegistration(
                space,
                ScmItemEvents.PULL_REQUEST,
                change,
                index.importRoot(imported, first).itemId()));

        long shown = previewed(item, account);
        assertThat(shown).isIn(first, second);
        rows.lose(tool, space, shown, repository, reader);
        long other = shown == first ? second : first;
        assertThat(previewed(item, account)).isEqualTo(other);

        rows.lose(tool, space, other, repository, reader);
        assertThat(references.preview(space, account, List.of(item))).isEmpty();
        assertThat(references.references(space, account, List.of(item))).isEmpty();
    }

    /** The connection that the preview names. */
    private long previewed(ItemRef item, long account) {
        var preview =
                references.preview(item.workspaceId(), account, List.of(item)).get(item.itemId());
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
