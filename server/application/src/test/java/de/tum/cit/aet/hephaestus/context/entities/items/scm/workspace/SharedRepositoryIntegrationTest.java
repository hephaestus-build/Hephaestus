package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.RepositoryConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Two connections of one workspace reach one repository, and exactly one of them reviews and writes there. */
class SharedRepositoryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private SharedRepositories repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ItemIndexService items;

    /** The database as the server reaches it, not as its owner. */
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate server;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();
    private Workspace workspace;
    private long id;
    private long owner;
    private long first;
    private long second;
    private long repository;
    private long provider;
    private long nativeId;
    private long issue;
    private long repositoryItem;
    private long issueItem;

    @BeforeEach
    void setUp() {
        repositories = fixtureSql.asWorkspaceCaller(repositories);
        items = fixtureSql.asWorkspaceCaller(items);
        String slug = "shared-" + UUID.randomUUID().toString().substring(0, 8);
        workspace = workspaces.save(Workspace.create(slug, "Course", slug, AccountType.ORG));
        id = workspace.getId();
        owner = Objects.requireNonNull(persistAccount("Owner").getId());
        workspaceMembershipService.createMembership(workspace, owner, WorkspaceRole.OWNER);
        connectActivitySource(workspace, ensureGitHubProvider());
        first = number("SELECT id FROM connection WHERE workspace_id=?", id);
        second = number("""
            INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
            SELECT workspace_id,kind,gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}',server_url,origin
            FROM connection WHERE id=? RETURNING id
            """, first);
        provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        repository = number("""
                INSERT INTO github.repository(server_id,native_id,name,name_with_owner,html_url,is_private,is_archived,is_disabled,visibility)
                VALUES (?,?,'work',?,'https://example.test/work',true,false,false,'PRIVATE') RETURNING id
                """, provider, nativeId, slug + "/work");
        issue = number("""
                INSERT INTO github.issue(server_id,native_id,repository_id,number,title,state,html_url,is_locked,comments_count)
                VALUES (?,?,?,1,'One','OPEN','https://example.test/work/1',false,0) RETURNING id
                """, provider, nativeId, repository);
        for (long connection : List.of(first, second))
            jdbc.update("""
                    INSERT INTO github.connected_repository(workspace_id,connection_id,server_id,native_id,name_with_owner,generated_paths)
                    VALUES (?,?,?,?,?,'{}')
                    """, id, connection, provider, nativeId, slug + "/work");
        repositoryItem = StoredWorkFixtures.selectPlace(id, first, repository).itemId();
        issueItem = StoredWorkFixtures.selectWork(id, repositoryItem, issue).itemId();
        StoredWorkFixtures.selectPlace(id, second, repository);
        var copy = WorkFixtures.supply(
                id, second, new ItemKind(ItemKind.GITHUB_ISSUE), Long.toString(nativeId), repositoryItem);
        assertThat(copy.itemId()).isEqualTo(issueItem);
    }

    @Test
    void shouldUseTheFirstConnectionUntilAnAdminChoosesAnother() {
        assertThat(repositories.list(id)).containsExactly(shared(first, false));
        assertThat(connectionOf(issueItem)).isEqualTo(first);
        assertThat(connectionOf(repositoryItem)).isEqualTo(first);

        assertThat(choose(second)).isEqualTo(shared(second, true));
        assertThat(choose(second)).isEqualTo(shared(second, true));

        assertThat(connectionOf(issueItem)).isEqualTo(second);
        assertThat(connectionOf(repositoryItem)).isEqualTo(second);
        assertThat(Objects.requireNonNull(items.findAll(id, List.of(repositoryItem, issueItem))
                                .get(issueItem))
                        .connectionId())
                .isEqualTo(second);
        assertThat(choose(first)).isEqualTo(shared(first, true));
        assertThat(choose(null)).isEqualTo(shared(first, false));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id=? AND entity_type='REPOSITORY_CONNECTION'",
                        Integer.class,
                        id))
                .isEqualTo(3);
    }

    @Test
    void shouldFallBackWhileTheChosenConnectionIsNotActive() {
        choose(second);
        jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", second);

        assertThat(repositories.list(id)).isEmpty();
        assertThat(connectionOf(issueItem)).isEqualTo(first);
        assertThatThrownBy(() -> choose(second)).isInstanceOf(EntityNotFoundException.class);

        jdbc.update("UPDATE connection SET state='ACTIVE' WHERE id=?", second);
        assertThat(connectionOf(issueItem)).isEqualTo(second);
    }

    @Test
    void aWriteWaitsForTheChoiceAndAPinnedActionRetainsItsOwner(
            @Autowired MeetingTransactions meetings, @Autowired ObservedItems observed) {
        var pinned = new Principal(id, first, provider, "github", "", "");
        var met = meetings.meet(
                Tx.stopping(() -> choose(second), "INSERT INTO repository_connection"),
                Tx.running(() -> asWriter(() -> observed.holdToAct(pinned, issueItem))));
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isFalse();
        boolean valid = asWriter(() -> observed.holdForAction(pinned, issueItem));
        assertThat(valid).isTrue();
        jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", first);
        boolean gone = asWriter(() -> observed.holdForAction(pinned, issueItem));
        assertThat(gone).isFalse();
    }

    @Test
    void aWaitingWriteReadsThePauseAfterItHoldsTheRepository(
            @Autowired MeetingTransactions meetings,
            @Autowired ObservedItems observed,
            @Autowired RepositoryConnections settings) {
        choose(second);
        var original = new Principal(id, first, provider, "github", "", "");
        var met = meetings.meet(
                Tx.stopping(
                        () -> asWriter(() -> {
                            settings.pause(id, provider, nativeId, second);
                            return true;
                        }),
                        "INSERT INTO repository_connection"),
                Tx.running(() -> asWriter(() -> observed.holdForAction(original, issueItem))));
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isFalse();
        assertThat(connectionOf(issueItem)).isNull();
        change(id, () -> settings.resume(id, provider, nativeId, second));
        assertThat(connectionOf(issueItem)).isEqualTo(second);
    }

    @Test
    void theFirstImportActivatesAChoiceMadeBeforeSync() {
        WorkFixtures.withdraw(id, second, repositoryItem);
        var chosen = choose(second);
        assertThat(chosen.chosenConnectionId()).isEqualTo(second);
        assertThat(chosen.actingConnectionId()).isEqualTo(first);
        assertThat(connectionOf(issueItem)).isEqualTo(first);
        StoredWorkFixtures.selectPlace(id, second, repository);
        assertThat(connectionOf(repositoryItem)).isEqualTo(second);
        assertThat(connectionOf(issueItem)).isNull();
        WorkFixtures.supply(id, second, new ItemKind(ItemKind.GITHUB_ISSUE), Long.toString(nativeId), repositoryItem);
        assertThat(connectionOf(issueItem)).isEqualTo(second);
    }

    @Test
    void aPauseStopsTheChosenRepositoryUntilResume(@Autowired RepositoryConnections settings) {
        choose(second);
        change(id, () -> settings.pause(id, provider, nativeId, second));
        assertThat(connectionOf(issueItem)).isNull();
        assertThat(connectionOf(repositoryItem)).isNull();
        assertThat(repositories.list(id).getFirst().actingConnectionId()).isNull();
        change(id, () -> settings.resume(id, provider, nativeId, second));
        assertThat(connectionOf(issueItem)).isEqualTo(second);
        choose(null);
        change(id, () -> settings.pause(id, provider, nativeId, first));
        assertThat(connectionOf(issueItem)).isEqualTo(second);
        change(id, () -> settings.resume(id, provider, nativeId, first));
        assertThat(connectionOf(issueItem)).isEqualTo(first);
        assertThat(number("SELECT count(*) FROM repository_connection WHERE workspace_id=?", id))
                .isZero();
    }

    @Test
    void aPausedConnectionKeepsItsRepositoryFromTheOtherConnection() {
        jdbc.update("UPDATE connection SET paused_at=now() WHERE id=?", first);

        assertThat(connectionOf(repositoryItem)).isEqualTo(first);
        assertThat(connectionOf(issueItem)).isEqualTo(first);

        assertThat(choose(second))
                .as("an admin moves the repository on purpose")
                .isEqualTo(shared(second, true));
        assertThat(connectionOf(issueItem)).isEqualTo(second);
    }

    @Test
    void erasingOneChoiceDoesNotAffectTheSameRepositoryInADifferentWorkspace(
            @Autowired RepositoryConnections settings) {
        String slug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        var other = workspaces.save(Workspace.create(slug, "Other", slug, AccountType.ORG));
        connectActivitySource(other, ensureGitHubProvider());
        long connection = number("SELECT id FROM connection WHERE workspace_id=?", other.getId());
        long root = StoredWorkFixtures.selectPlace(other.getId(), connection, repository)
                .itemId();
        choose(second);
        change(other.getId(), () -> settings.pause(other.getId(), provider, nativeId, connection));
        assertThat(connectionOf(issueItem)).isEqualTo(second);
        assertThat(items.find(other.getId(), root).orElseThrow().ref().connectionId())
                .isNull();
        change(id, () -> settings.erase(id, second));
        assertThat(connectionOf(issueItem)).isEqualTo(first);
        assertThat(items.find(other.getId(), root).orElseThrow().ref().connectionId())
                .isNull();
        change(other.getId(), () -> settings.remove(other.getId(), provider, nativeId, connection));
        assertThat(items.find(other.getId(), root).orElseThrow().ref().connectionId())
                .isEqualTo(connection);
    }

    @Test
    void shouldUseAConnectionThatReadsTheRepositoryBeforeTheChosenOne() {
        choose(second);
        WorkFixtures.withdraw(id, second, repositoryItem);
        assertThat(connectionOf(issueItem)).isEqualTo(first);

        WorkFixtures.withdraw(id, first, repositoryItem);
        assertThat(connectionOf(repositoryItem)).isNull();
        assertThat(items.find(id, repositoryItem).orElseThrow().removed()).isTrue();
    }

    @Test
    void shouldRefuseAMemberAnotherWorkspaceAndAConnectionThatDoesNotReachTheRepository() {
        long member = Objects.requireNonNull(persistAccount("Member").getId());
        workspaceMembershipService.createMembership(workspace, member, WorkspaceRole.MEMBER);
        assertThatThrownBy(() -> repositories.choose(id, repository, second, member))
                .isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> choose(Long.MAX_VALUE))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        String slug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        var other = workspaces.save(Workspace.create(slug, "Other", slug, AccountType.ORG));
        workspaceMembershipService.createMembership(other, owner, WorkspaceRole.OWNER);
        assertThatThrownBy(() -> repositories.choose(other.getId(), repository, second, owner))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(repositories.list(id)).containsExactly(shared(first, false));
    }

    @Test
    void shouldOnlyWithdrawAndSupplyCopiesInTheBoundWorkspace() {
        String slug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        long other = workspaces
                .save(Workspace.create(slug, "Other", slug, AccountType.ORG))
                .getId();
        choose(second);
        String setting = "UPDATE repository_connection SET paused_at=now() WHERE workspace_id=" + id;
        assertThatThrownBy(() -> fixtureSql.read(
                        rows -> rows.queryForList("SELECT * FROM repository_connection WHERE workspace_id=?", id)))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThatThrownBy(() -> fixtureSql.write(rows -> rows.update(setting)))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasStackTraceContaining("no workspace is bound");
        assertThat(bound(other, setting)).isZero();
        String choice =
                "INSERT INTO repository_connection(workspace_id, server_id, native_id, connection_id, chosen) VALUES ("
                        + other + "," + provider + "," + nativeId + "," + second + ",true)";
        assertThatThrownBy(() -> bound(other, choice)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> bound(
                        id,
                        "INSERT INTO repository_connection(workspace_id, server_id, native_id, connection_id) VALUES ("
                                + id + "," + provider + "," + nativeId + "," + first + ")"))
                .isInstanceOf(DataIntegrityViolationException.class);
        String withdraw = "DELETE FROM item_connection WHERE workspace_id=" + id + " AND connection_id=" + second
                + " AND item_id=" + issueItem;
        assertThat(bound(other, withdraw)).isZero();
        assertThat(bound(id, withdraw)).isOne();
        String restore =
                "INSERT INTO item_connection(workspace_id,connection_id,item_id,server_id,source_tool,parent_item_id)"
                        + " SELECT workspace_id," + second + ",id,server_id,source_tool," + repositoryItem
                        + " FROM item WHERE workspace_id=" + id + " AND id=" + issueItem;
        assertThatThrownBy(() -> bound(other, restore)).isInstanceOf(PermissionDeniedDataAccessException.class);
        assertThat(bound(id, restore)).isOne();
        assertThat(items.find(id, issueItem).orElseThrow().removed()).isFalse();
    }

    private boolean asWriter(Supplier<Boolean> write) {
        return OrganizationJobs.workspace(id)
                .call(() -> Objects.requireNonNull(transactions.execute(status -> write.get())));
    }

    private void change(long workspaceId, Runnable change) {
        OrganizationJobs.workspace(workspaceId).run(() -> transactions.executeWithoutResult(status -> change.run()));
    }

    private int bound(long workspaceId, String call) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspaceId);
            return server.update(call);
        }));
    }

    private SharedRepository shared(long connection, boolean chosen) {
        return new SharedRepository(
                repository,
                workspace.getWorkspaceSlug() + "/work",
                provider,
                nativeId,
                connection,
                chosen ? connection : null,
                List.of(first, second));
    }

    private @Nullable Long connectionOf(long itemId) {
        return items.find(id, itemId).orElseThrow().ref().connectionId();
    }

    private long number(String sql, Object... values) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, values));
    }

    private SharedRepository choose(@Nullable Long connection) {
        return repositories.choose(id, repository, connection, owner);
    }
}
