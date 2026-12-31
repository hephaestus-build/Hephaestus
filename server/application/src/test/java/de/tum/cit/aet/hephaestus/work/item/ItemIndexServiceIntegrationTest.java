package de.tum.cit.aet.hephaestus.work.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private DataSource dataSource;

    @Test
    void shouldKeepTheItemLockUntilTheCallerCommitsAndRefuseAnotherWorkspace() {
        long workspace = workspace();
        long foreignWorkspace = workspace();
        var item = imported(workspace, "scm.repository", 1L);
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
    void shouldReadItemsOnlyInTheirWorkspaceAndReportARemovedOne() {
        long workspace = workspace();
        long foreign = workspace();
        var kept = imported(workspace, "scm.issue", 900000101L);
        var removed = imported(workspace, "scm.issue", 900000102L);
        var other = imported(foreign, "scm.issue", 900000103L);
        assertThat(writer.remove(workspace, removed.itemId(), Instant.now())).isTrue();

        assertThat(reads.items(workspace, Set.of(kept.itemId(), removed.itemId(), other.itemId())))
                .extracting(WorkItems.Stored::id)
                .containsExactlyInAnyOrder(kept.itemId(), removed.itemId());
        assertThat(reads.directory(workspace, "scm.issue", 0, 1))
                .isEqualTo(new WorkItems.Directory(List.of(removed.itemId()), 2));
        assertThat(reads.directory(workspace, "scm.issue", 1, 1))
                .isEqualTo(new WorkItems.Directory(List.of(kept.itemId()), 2));
        var jdbc = new JdbcTemplate(dataSource);
        for (var item : List.of(kept, removed))
            jdbc.update(
                    "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)"
                            + " VALUES(gen_random_uuid(),?,?,'scm.issue.opened','v1',now(),'WEBHOOK')",
                    workspace,
                    item.itemId());
        assertThat(reads.scopeItems(workspace, "scm.issue", Instant.EPOCH, Instant.parse("9999-01-01T00:00:00Z"), 2))
                .containsExactly(kept.itemId());
        assertThat(writer.findAll(workspace, List.of(kept.itemId(), removed.itemId(), other.itemId())))
                .containsOnlyKeys(kept.itemId(), removed.itemId())
                .containsEntry(kept.itemId(), kept);
        assertThat(writer.find(workspace, kept.itemId()))
                .contains(new ItemIndexService.IndexedItem(kept, false, kept.connectionId(), true));
        assertThat(writer.find(workspace, removed.itemId()))
                .contains(new ItemIndexService.IndexedItem(removed, true, removed.connectionId(), true));
        assertThat(writer.find(workspace, other.itemId())).isEmpty();
    }

    @Test
    void shouldResolveSourceIdentityWithinItsWorkspaceAndKindAfterRemoval() {
        long workspace = workspace();
        long foreign = workspace();
        long sourceId = 900000001L;
        var pull = writer.upsert(new ItemRegistration(workspace, new ItemKind("test.pull_request"), sourceId, null));
        var issue = writer.upsert(new ItemRegistration(workspace, new ItemKind("test.issue"), sourceId, null));
        var other = writer.upsert(new ItemRegistration(foreign, new ItemKind("test.pull_request"), sourceId, null));
        assertThat(pull.itemId()).isNotEqualTo(sourceId);
        assertThat(writer.remove(workspace, pull.itemId(), Instant.now())).isTrue();
        var source = new ItemIndexService.Source("test.pull_request", sourceId);
        assertThat(writer.idsOfSources(workspace, List.of(source)))
                .containsOnlyKeys(pull.itemId())
                .containsEntry(pull.itemId(), source);
        assertThat(writer.idsOfSources(foreign, List.of(source)))
                .containsOnlyKeys(other.itemId())
                .containsEntry(other.itemId(), source);
        assertThat(writer.findSource(workspace, "test.pull_request", sourceId)).contains(pull);
        assertThat(writer.findSource(workspace, "test.issue", sourceId)).contains(issue);
        assertThat(writer.findSource(foreign, "test.pull_request", sourceId)).contains(other);
        assertThat(writer.findSource(workspace, "test.pull_request", sourceId + 1))
                .isEmpty();
    }

    /** PostgreSQL takes at most 65,535 parameters in one statement. */
    @Test
    void shouldFindTheWorkspacesOfMoreSourcesThanAStatementHasParameters() {
        long workspace = workspace();
        long ofAnotherKind = workspace();
        long first = ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE / 2);
        var sourceIds = LongStream.range(first, first + 65_536).boxed().toList();
        imported(workspace, "scm.repository", sourceIds.getLast());
        imported(ofAnotherKind, "scm.issue", sourceIds.getLast());

        assertThat(writer.workspacesWithSources(Set.of("scm.repository"), sourceIds))
                .containsExactly(workspace);
        assertThat(writer.workspacesHoldingSources("scm.repository", sourceIds)).containsExactly(workspace);
    }

    @Test
    void shouldRefuseToRestoreAnImportThatNoConnectionReads() {
        long workspace = workspace();
        var item = imported(workspace, "scm.repository", 1L);
        assertThat(writer.remove(workspace, item.itemId(), Instant.now())).isTrue();
        assertThat(writer.restore(workspace, item.itemId())).isFalse();
        assertThat(writer.reconnect(item, WorkspaceTestFixtures.sourceId(workspace)))
                .isEqualTo(item);
        assertThat(writer.find(workspace, item.itemId()).orElseThrow().removed())
                .isFalse();
    }

    @Test
    void shouldKeepIdentityAcrossRemoveAndRestore() {
        long workspace = workspace();
        var repository = imported(workspace, "scm.repository", 1L);
        var registration = new ItemRegistration(workspace, new ItemKind("scm.issue"), 2L, repository.itemId());
        var item = writer.upsert(registration);
        assertThat(writer.upsert(registration)).isEqualTo(item);
        assertThat(writer.remove(workspace, item.itemId(), Instant.now())).isTrue();
        assertThat(writer.remove(workspace, item.itemId(), Instant.now())).isFalse();
        assertThat(writer.restore(workspace, item.itemId())).isTrue();
        assertThat(writer.restore(workspace, item.itemId())).isFalse();
        assertThat(items.findByIdAndWorkspaceId(item.itemId(), workspace))
                .get()
                .extracting(Item::getRemovedAt)
                .isNull();
    }

    @Test
    void shouldRejectParentFromAnotherWorkspace() {
        long workspace = workspace();
        var parent = imported(workspace, "scm.repository", 1L);
        long otherWorkspace = workspace();
        assertThatThrownBy(() -> writer.upsert(
                        new ItemRegistration(otherWorkspace, new ItemKind("scm.pull_request"), 2L, parent.itemId())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectReparentingAnExistingSourceItem() {
        long workspace = workspace();
        var first = imported(workspace, "scm.repository", 1L);
        var second = imported(workspace, "scm.repository", 2L);
        var original = writer.upsert(new ItemRegistration(workspace, new ItemKind("scm.issue"), 3L, first.itemId()));

        assertThatThrownBy(() ->
                        writer.upsert(new ItemRegistration(workspace, new ItemKind("scm.issue"), 3L, second.itemId())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(items.findByIdAndWorkspaceId(original.itemId(), workspace))
                .get()
                .extracting(Item::getParentId)
                .isEqualTo(first.itemId());
    }

    @Test
    void shouldRefuseForeignRemoveAndRestoreWithoutChangingTheItem() {
        long workspace = workspace();
        long foreign = workspace();
        var item = imported(workspace, "scm.repository", 1L);
        assertThat(writer.remove(foreign, item.itemId(), Instant.now())).isFalse();
        assertThat(items.findByIdAndWorkspaceId(item.itemId(), workspace))
                .get()
                .extracting(Item::getRemovedAt)
                .isNull();
        Instant removedAt = Instant.parse("2026-10-14T10:00:00Z");
        assertThat(writer.remove(workspace, item.itemId(), removedAt)).isTrue();
        assertThat(writer.restore(foreign, item.itemId())).isFalse();
        assertThat(items.findByIdAndWorkspaceId(item.itemId(), workspace))
                .get()
                .extracting(Item::getRemovedAt)
                .isEqualTo(removedAt);
    }

    @Test
    void shouldReachTheConnectionsOfOneWorkspaceOnlyWhenTheTransactionIsBoundToIt() {
        long workspace = workspace();
        long foreign = workspace();
        var own = imported(workspace, "scm.repository", 1L);
        var other = imported(foreign, "scm.repository", 1L);
        var jdbc = new JdbcTemplate(dataSource);
        String read = "SELECT item_id FROM item_connection WHERE item_id IN (?,?)";
        // A job of the instance reads one stored source again for the items of every workspace.
        assertThat(jdbc.queryForList(read, Long.class, own.itemId(), other.itemId()))
                .containsExactlyInAnyOrder(own.itemId(), other.itemId());

        var end = Timestamp.from(Instant.now());
        long connection = WorkspaceTestFixtures.sourceId(foreign);
        for (var change : List.of(
                new Change("SELECT item_connect(?,?,?)", List.of(foreign, other.itemId(), connection)),
                new Change("SELECT item_disconnect(?,?,?,?)", List.of(foreign, other.itemId(), connection, end)),
                new Change("SELECT item_end(?,?,?)", List.of(foreign, other.itemId(), end)),
                new Change("SELECT item_restore(?,?)", List.of(foreign, other.itemId())))) {
            transactions.executeWithoutResult(status -> {
                status.setRollbackOnly();
                jdbc.queryForObject(
                        "SELECT set_config('hephaestus.owner_workspace',?,true)",
                        String.class,
                        Long.toString(workspace));
                assertThat(jdbc.queryForList(read, Long.class, own.itemId(), other.itemId()))
                        .containsExactly(own.itemId());
                assertThatThrownBy(() -> jdbc.queryForObject(
                                change.sql(), Boolean.class, change.arguments().toArray()))
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                failure -> assertThat(failure.getSQLState())
                                        .as(change.sql())
                                        .isEqualTo("42501"));
            });
        }
        assertThat(writer.find(foreign, other.itemId()).orElseThrow().removed()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldActThroughTheChosenConnectionAndThroughTheOtherOneWhenThatImportEnds(IdentityProviderType tool) {
        long workspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("item-" + UUID.randomUUID()))
                .getId();
        long first = connection(workspaceId, tool, 42L);
        long second = connection(workspaceId, tool, 43L);
        var jdbc = new JdbcTemplate(dataSource);
        var provider = providers
                .findById(WorkspaceTestFixtures.providerOf(workspaceId, first))
                .orElseThrow();
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var place = StoredWorkFixtures.place(jdbc, provider, "acting/" + nativeId, nativeId, "PRIVATE");
        var registration = new ItemRegistration(workspaceId, new ItemKind("scm.repository"), place.id(), null);
        for (long connection : List.of(first, second)) {
            StoredWorkFixtures.connect(jdbc, workspaceId, connection, place);
            writer.importRoot(registration, connection);
        }
        long item = writer.importRoot(registration, first).itemId();
        String acting = "SELECT connection_id FROM item_source WHERE item_id=?";
        assertThat(jdbc.queryForObject(acting, Long.class, item)).isEqualTo(first);

        jdbc.update(
                "DELETE FROM " + place.connectedTable() + " WHERE workspace_id=? AND connection_id=?",
                workspaceId,
                first);
        assertThat(jdbc.queryForObject(acting, Long.class, item))
                .as("without a choice, a connection that still reads the repository")
                .isEqualTo(second);
        StoredWorkFixtures.connect(jdbc, workspaceId, first, place);
        assertThat(jdbc.queryForObject(acting, Long.class, item)).isEqualTo(first);

        jdbc.update(
                "UPDATE " + place.connectedTable() + " SET chosen_to_act=true WHERE workspace_id=? AND connection_id=?",
                workspaceId,
                second);
        assertThat(jdbc.queryForObject(acting, Long.class, item)).isEqualTo(second);

        jdbc.queryForObject(
                "SELECT item_disconnect(?,?,?,?)",
                Boolean.class,
                workspaceId,
                item,
                second,
                Timestamp.from(Instant.now()));
        assertThat(jdbc.queryForObject(acting, Long.class, item)).isEqualTo(first);
        assertThat(writer.find(workspaceId, item).orElseThrow().removed()).isFalse();
    }

    private long connection(long workspace, IdentityProviderType tool, long account) {
        var connection = tool == IdentityProviderType.GITHUB
                ? new Connection(workspace, IntegrationKind.GITHUB, new GitHubAppConfig(workspace + account, null))
                : new Connection(
                        workspace,
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://gitlab.example.com", account, null));
        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(account, AccountType.ORG, "acting-" + account, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection).getId();
    }

    private record Change(String sql, List<Object> arguments) {}

    private ItemRef imported(long workspace, String kind, long source) {
        return writer.importRoot(
                new ItemRegistration(workspace, new ItemKind(kind), source, null),
                WorkspaceTestFixtures.sourceId(workspace));
    }

    private long workspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("item-" + UUID.randomUUID()));
        WorkspaceTestFixtures.connectGitLab(connections, workspace, "https://gitlab.example.com");
        WorkspaceTestFixtures.providerOf(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()));
        return workspace.getId();
    }
}
