package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
    private long issue;
    private long repositoryItem;
    private long issueItem;

    @BeforeEach
    void setUp() {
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
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        repository = number("""
                INSERT INTO github.repository(provider_id,native_id,name,name_with_owner,html_url,is_private,is_archived,is_disabled,visibility)
                VALUES (?,?,'work',?,'https://example.test/work',true,false,false,'PRIVATE') RETURNING id
                """, provider, nativeId, slug + "/work");
        issue = number("""
                INSERT INTO github.issue(provider_id,native_id,repository_id,number,title,state,html_url,is_locked,comments_count)
                VALUES (?,?,?,1,'One','OPEN','https://example.test/work/1',false,0) RETURNING id
                """, provider, nativeId, repository);
        for (long connection : List.of(first, second))
            jdbc.update("""
                    INSERT INTO github.connected_repository(workspace_id,connection_id,provider_id,native_id,name_with_owner,generated_paths)
                    VALUES (?,?,?,?,?,'[]')
                    """, id, connection, provider, nativeId, slug + "/work");
        repositoryItem = number("""
            INSERT INTO item(workspace_id,source_tool,kind,source_id) VALUES (?,'GITHUB','scm.repository',?) RETURNING id
            """, id, repository);
        issueItem = number("""
            INSERT INTO item(workspace_id,source_tool,kind,source_id,parent_id)
            VALUES (?,'GITHUB','scm.issue',?,?) RETURNING id
            """, id, issue, repositoryItem);
        for (long connection : List.of(second, first))
            jdbc.queryForObject("SELECT item_connect(?,?,?)", Boolean.class, id, repositoryItem, connection);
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
    void shouldUseAConnectionThatReadsTheRepositoryBeforeTheChosenOne() {
        choose(second);
        jdbc.queryForObject("SELECT item_disconnect(?,?,?,now())", Boolean.class, id, repositoryItem, second);
        assertThat(connectionOf(issueItem)).isEqualTo(first);

        // The work ended, and the connection that read it last still says why nobody reads it.
        jdbc.queryForObject("SELECT item_disconnect(?,?,?,now())", Boolean.class, id, repositoryItem, first);
        assertThat(connectionOf(repositoryItem)).isEqualTo(first);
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
    void shouldLetTheServerEndAnItemOnlyThroughTheFunctionsAndOnlyInItsWorkspace() {
        for (String write : List.of(
                "INSERT INTO item(workspace_id,source_tool,kind,source_id,removed_at) VALUES (" + id
                        + ",'GITHUB','scm.repository',1,now())",
                "UPDATE item SET removed_at=now() WHERE id=" + issueItem))
            assertThatThrownBy(() -> server.update(write))
                    .as(write)
                    .hasMessageContaining("permission denied for table item");

        String slug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        long other = workspaces
                .save(Workspace.create(slug, "Other", slug, AccountType.ORG))
                .getId();
        String end = "SELECT item_end(" + id + "," + issueItem + ",now())";
        String restore = "SELECT item_restore(" + id + "," + issueItem + ")";
        assertRefused(other, end);
        assertThat(items.find(id, issueItem).orElseThrow().removed()).isFalse();
        assertThat(bound(id, end)).isTrue();
        assertRefused(other, restore);
        assertThat(items.find(id, issueItem).orElseThrow().removed()).isTrue();
        assertThat(bound(id, restore)).isTrue();
        assertThat(items.find(id, issueItem).orElseThrow().removed()).isFalse();
    }

    private void assertRefused(long workspaceId, String call) {
        assertThatThrownBy(() -> bound(workspaceId, call))
                .as(call)
                .hasMessageContaining("a transaction of one workspace ends only its own items");
    }

    private @Nullable Boolean bound(long workspaceId, String call) {
        return transactions.execute(status -> {
            owners.ofWorkspaceJob(workspaceId);
            return server.queryForObject(call, Boolean.class);
        });
    }

    private SharedRepository shared(long connection, boolean chosen) {
        return new SharedRepository(
                repository, workspace.getWorkspaceSlug() + "/work", connection, chosen, List.of(first, second));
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
