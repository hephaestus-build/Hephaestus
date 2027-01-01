package de.tum.cit.aet.hephaestus.work.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.api.ItemImports.Imported;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.util.Objects;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class ItemIndexServiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ItemIndexService writer;

    @Autowired
    private WorkItems reads;

    @Autowired
    private ItemRepository items;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SourceProviderNamespaces servers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ItemImports imports;

    @ParameterizedTest
    @EnumSource(value = IdentityProviderType.class, names = {"GITHUB", "GITLAB"})
    void shouldKeepOneItemAndSeparateImportsAfterReconnection(IdentityProviderType tool) {
        long workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("imports-" + UUID.randomUUID())).getId();
        var first = connected(workspace, tool, 42);
        var second = connected(workspace, tool, 43);
        var elsewhere = connected(workspaces.save(WorkspaceTestFixtures.activeWorkspace("other-" + UUID.randomUUID())).getId(), tool, 42);
        var root = new ItemKind(tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT);
        var issue = new ItemKind(tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_ISSUE : ItemKind.GITLAB_WORK_ITEM);
        var change = new ItemKind(tool == IdentityProviderType.GITHUB ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST);
        var a = open(first, root, "root", null);
        var b = open(second, root, "root", null);
        var other = open(elsewhere, root, "root", null);
        assertThat(a.itemId()).isEqualTo(b.itemId()).isNotEqualTo(other.itemId());
        assertThat(a.importId()).isNotEqualTo(b.importId());
        assertThat(writer.imports(first.toRef())).doesNotContain(a.itemId());
        var another = open(first, root, "another", null);
        long previous = 0;
        for (var kind : List.of(issue, change)) {
            var left = open(first, kind, "123", a);
            var right = open(second, kind, "123", b);
            assertThat(left.itemId()).isEqualTo(right.itemId()).isNotEqualTo(previous);
            previous = left.itemId();
            assertThatThrownBy(() -> open(first, kind, "123", other)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> open(first, kind, "123", another)).isInstanceOf(IllegalStateException.class);
            assertThat(writer.childIds(workspace, a.itemId())).containsExactly(left.itemId());
            assertThat(reads.repositoryItemId(workspace, left.itemId())).isEqualTo(a.itemId());
            assertThat(left.importId()).isNotEqualTo(right.importId());
            assertThatThrownBy(() -> transactions.execute(status -> imports.open(first.toRef(), version(first), kind, "123", b)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> transactions.execute(status -> imports.end(a)))
                    .isInstanceOf(IllegalStateException.class);
            transactions.executeWithoutResult(status -> {
                assertThat(imports.open(first.toRef(), version(first), kind, "123", a)).isEqualTo(left);
                assertThat(imports.end(left)).isTrue();
                assertThat(items.findByIdAndWorkspaceId(left.itemId(), workspace).orElseThrow().getRemovedAt()).isNull();
                var again = imports.open(first.toRef(), version(first), kind, "123", a);
                assertThat(again.itemId()).isEqualTo(left.itemId());
                assertThat(again.importId()).isNotEqualTo(left.importId());
                assertThat(imports.end(left)).isFalse();
                assertThat(imports.resolve(left)).isEmpty();
                assertThat(imports.resolve(again)).contains(new ItemRef(workspace, left.itemId(), kind,
                        tool.name(), a.itemId(), first.getId(), again.importId(), null));
                assertThat(imports.resolve(right)).isPresent();
                assertThat(imports.end(again)).isTrue();
                assertThat(imports.end(right)).isTrue();
            });
            assertThat(items.findByIdAndWorkspaceId(left.itemId(), workspace).orElseThrow().getRemovedAt()).isNotNull();
        }
        transactions.executeWithoutResult(status -> assertThat(imports.end(a)).isTrue());
        assertThat(writer.imports(second.toRef())).contains(b.itemId());
        transactions.executeWithoutResult(status -> {
            assertThat(imports.resolve(a)).isEmpty();
            assertThat(imports.resolve(b)).isPresent();
        });
        assertThatThrownBy(() -> transactions.execute(status -> imports.open(first.toRef(), version(first), issue, "123", a)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.execute(status -> imports.open(first.toRef(),
                new ConnectionVersion(first.getLifecycleGeneration() + 1, first.getCredentialsGeneration()), root, "root", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    private Connection connected(long workspace, IdentityProviderType tool, long account) {
        var connection = tool == IdentityProviderType.GITHUB
                ? new Connection(workspace, IntegrationKind.GITHUB, new GitHubAppConfig(workspace + account, null))
                : new Connection(
                        workspace,
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://gitlab.example.com", account, null));
        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(account, AccountType.ORG, "acting-" + account, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return Objects.requireNonNull(transactions.execute(status -> {
            servers.holdBeforeConnection();
            var server = Objects.requireNonNull(servers.ensure(connection.getKind(), connection.getConfig()));
            var stored = connections.saveAndFlush(connection);
            new JdbcTemplate(dataSource).update(
                    "UPDATE connection SET server_id=? WHERE workspace_id=? AND id=?", server, workspace, stored.getId());
            return stored;
        }));
    }

    private static ConnectionVersion version(Connection connection) {
        return new ConnectionVersion(connection.getLifecycleGeneration(), connection.getCredentialsGeneration());
    }

    @Test
    void shouldKeepTheItemLockUntilTheCallerCommitsAndRefuseAnotherWorkspace() {
        long workspace = workspace();
        long foreignWorkspace = workspace();
        var item = root(workspace);
        assertThatThrownBy(() -> writer.lock(workspace, item.itemId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        transactions.executeWithoutResult(status -> {
            writer.lock(workspace, item.itemId());
            try (var connection = dataSource.getConnection();
                    var statement = connection.prepareStatement(
                            "SELECT id FROM item WHERE workspace_id=? AND id=? FOR UPDATE NOWAIT")) {
                statement.setLong(1, workspace);
                statement.setLong(2, item.itemId());
                assertThatThrownBy(statement::executeQuery)
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
            } catch (SQLException failure) {
                throw new IllegalStateException(failure);
            }
        });
        transactions.executeWithoutResult(status -> writer.lock(workspace, item.itemId()));
        assertThatThrownBy(
                        () -> transactions.executeWithoutResult(status -> writer.lock(foreignWorkspace, item.itemId())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldReadOnlyOwnItemsIncludingWithdrawalsAndExcludeWithdrawalsFromActiveScopes() {
        long workspace = workspace();
        long foreign = workspace();
        var source = connected(workspace, IdentityProviderType.GITHUB, 42);
        var parent = open(source, new ItemKind(ItemKind.GITHUB_REPOSITORY), "root", null);
        var kind = new ItemKind(ItemKind.GITHUB_ISSUE);
        var kept = open(source, kind, "101", parent);
        var removed = open(source, kind, "102", parent);
        var other = root(foreign);
        var jdbc = new JdbcTemplate(dataSource);
        for (var item : List.of(kept, removed)) {
            jdbc.update("""
                    INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                    VALUES(gen_random_uuid(),?,?,'github.issue.opened','v1',now(),'WEBHOOK')
                    """, workspace, item.itemId());
        }
        transactions.executeWithoutResult(status -> {
            assertThat(imports.end(new Imported(foreign, source.getId(), kept.itemId(), kept.importId()))).isFalse();
            assertThat(imports.end(removed)).isTrue();
        });
        var ids = Set.of(kept.itemId(), removed.itemId(), other.itemId());
        assertThat(reads.items(workspace, ids)).extracting(WorkItems.Stored::id)
                .containsExactlyInAnyOrder(kept.itemId(), removed.itemId());
        assertThat(reads.directory(workspace, kind.value(), 0, 1))
                .isEqualTo(new WorkItems.Directory(List.of(removed.itemId()), 2));
        assertThat(reads.directory(workspace, kind.value(), 1, 1))
                .isEqualTo(new WorkItems.Directory(List.of(kept.itemId()), 2));
        assertThat(reads.scopeItems(workspace, kind.value(), Instant.EPOCH, Instant.parse("9999-01-01T00:00:00Z"), 2))
                .containsExactly(kept.itemId());
        assertThat(writer.findAll(workspace, ids)).containsOnlyKeys(kept.itemId(), removed.itemId());
        assertThat(writer.find(workspace, kept.itemId()).orElseThrow().removed()).isFalse();
        assertThat(writer.find(workspace, removed.itemId()).orElseThrow().removed()).isTrue();
        assertThat(writer.find(workspace, other.itemId())).isEmpty();
        var many = LongStream.rangeClosed(-65536, -1).boxed().collect(Collectors.toSet());
        many.addAll(ids);
        assertThat(reads.kinds(workspace, many)).containsOnlyKeys(kept.itemId(), removed.itemId());
    }

    @Test
    void shouldDenyReadsAndWritesToTheOtherWorkspaceAtTheDatabase() {
        var own = root(workspace());
        var other = root(workspace());
        var jdbc = new JdbcTemplate(dataSource);
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.queryForObject("SELECT set_config('hephaestus.owner_workspace',?,true)",
                    String.class, Long.toString(own.workspaceId()));
            assertThat(jdbc.queryForList("SELECT item_id FROM item_connection WHERE id IN (?,?)",
                    Long.class, own.importId(), other.importId())).containsExactly(own.itemId());
            assertThat(jdbc.update("UPDATE item_connection SET ended_at=now() WHERE id=?", other.importId())).isZero();
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO item_connection(workspace_id,connection_id,item_id,server_id,source_tool,started_at)
                    VALUES (?,?,?,1,'GITHUB',now())
                    """, other.workspaceId(), other.connectionId(), other.itemId()))
                    .rootCause().isInstanceOfSatisfying(SQLException.class,
                            failure -> assertThat(failure.getSQLState()).isEqualTo("42501"));
        });
        transactions.executeWithoutResult(status -> assertThat(imports.resolve(other)).isPresent());
    }

    private Imported root(long workspace) {
        return open(connected(workspace, IdentityProviderType.GITHUB, 42),
                new ItemKind(ItemKind.GITHUB_REPOSITORY), "root", null);
    }

    private Imported open(Connection source, ItemKind kind, String key, @Nullable Imported parent) {
        return Objects.requireNonNull(transactions.execute(status ->
                imports.open(source.toRef(), version(source), kind, key, parent)));
    }

    private long workspace() {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace("item-" + UUID.randomUUID())).getId();
    }
}
