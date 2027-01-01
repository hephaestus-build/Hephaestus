package de.tum.cit.aet.hephaestus.work.integrations.gitlab.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Each store finds, exports and erases the rows of one person, and leaves the rows of another person. */
class GitLabPersonDataIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://gitlab.example.test";

    @Autowired
    private GitLabPersonData personData;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    private Workspace workspace;
    private IdentityProvider provider;
    private long providerId;
    private long person;
    private long other;
    private long authoredChange;

    @BeforeEach
    void storeTheWorkOfTwoPeople(
            @Autowired WorkspaceRepository workspaces, @Autowired ConnectionRepository connections) {
        workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("privacy"), SERVER);
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        providerId = Objects.requireNonNull(provider.getId());
        person = user();
        other = user();
        fixtureSql.write(rows -> {
            owners.ofWorkspaceJob(workspace.getId());
            authoredChange = store(person);
            store(other);
        });
    }

    @Test
    void findsThePeopleAndCommitsOnlyOnTheRequestedChange(
            @Autowired WorkPeople people,
            @Autowired RecordedScmWork recorded,
            @Autowired TransactionTemplate transactions) {
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT project_id FROM gitlab.merge_request WHERE id=?", Long.class, authoredChange));
        long commit = id();
        jdbc.update("""
                INSERT INTO git_commit (id,repository_id,sha,message,authored_at,committed_at,additions,deletions,
                    changed_files,author_id) VALUES (?,?,?,'Patch',now(),now(),1,0,1,?)
                """, commit, repository, "a".repeat(40), other);
        jdbc.update(
                "INSERT INTO gitlab.merge_request_commit (merge_request_id,commit_id) VALUES (?,?)",
                authoredChange,
                commit);
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            var change = List.of(authoredChange);
            assertThat(recorded.peopleOn(change).get(authoredChange)).containsExactlyInAnyOrder(person, other);
            assertThat(people.itemsNaming(List.of(other))).contains(authoredChange);
            assertThat(people.changesWrittenBy(List.of(other))).containsExactly(authoredChange);
            assertThat(people.changesWrittenBy(List.of(person))).isEmpty();
            assertThat(recorded.withUnlinkedAuthors(change)).isEmpty();
            assertThat(recorded.repositoriesWithUnlinkedAuthors(List.of(repository, -1L)))
                    .containsExactly(-1L);
            assertThat(recorded.commitRepositoriesOf(new PersonScope(null, List.of(), List.of(other))))
                    .containsExactly(repository);
        });
    }

    @Test
    void shouldFindExportAndEraseEachRowOfThePersonOnly(@Autowired TransactionTemplate transactions) {
        var scope = new PersonScope(null, List.of(), List.of(person));
        var others = new PersonScope(null, List.of(), List.of(other));
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            assertThat(personData.named(List.of(person, other))).containsExactlyInAnyOrder(person, other);

            for (var store : personData.stores()) {
                var selection = store.select(scope);
                assertThat(selection.rows()).as(store.store()).hasSize(1);
                var exported = ((PersonDataCatalog.Store) store).export(selection, scope);
                assertThat(exported).as(store.store()).hasSize(1);
                if (store.store().equals("gitlab.merge_request")) {
                    assertThat(exported.getFirst().toString()).contains("work-" + person);
                }
                assertThat(store.erase(selection, scope)).as(store.store()).isEqualTo(1);
            }
        });
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            assertThat(personData.named(List.of(person, other))).containsExactly(other);
            for (var store : personData.stores()) {
                assertThat(store.left(scope).rows()).as(store.store()).isEmpty();
                assertThat(store.select(others).rows()).as(store.store()).hasSize(1);
            }
        });
        for (String table : List.of("note", "milestone", "issue", "merge_request")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab." + table + " t WHERE to_jsonb(t)::text LIKE ?",
                            Long.class,
                            "%words of " + person + ".%"))
                    .as("the text in %s", table)
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab." + table + " t WHERE to_jsonb(t)::text LIKE ?",
                            Long.class,
                            "%words of " + other + ".%"))
                    .as("the text of the other person in %s", table)
                    .isEqualTo(1);
        }
        assertRedacted();
        syncChange(authoredChange, person);
        assertRedacted();
        assertThat(jdbc.queryForObject(
                        "SELECT source_branch FROM gitlab.merge_request WHERE author_id = ?", String.class, other))
                .isEqualTo("work-" + other);
    }

    private void assertRedacted() {
        assertThat(jdbc.queryForObject(
                        "SELECT source_branch IS NULL FROM gitlab.merge_request WHERE id = ?",
                        Boolean.class,
                        authoredChange))
                .isTrue();
    }

    private void syncChange(long id, long user) {
        jdbc.update("""
                UPDATE gitlab.merge_request
                SET source_branch = ?
                WHERE id = ?
                """, "work-" + user, id);
    }

    private long user() {
        return Objects.requireNonNull(
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "person-" + UUID.randomUUID(), provider))
                        .getId());
    }

    /** One row for each store of {@link GitLabPersonData}. */
    private long store(long user) {
        String words = "words of " + user + ".";
        long group = id();
        long project = id();
        long milestone = id();
        long issue = id();
        long change = id();
        long discussion = id();
        String path = "group-" + group;
        jdbc.update(
                "INSERT INTO gitlab.\"group\" (id, native_id, provider_id, full_path, workspace_id, connection_id) VALUES (?, ?, ?, ?, ?, ?)",
                group,
                nativeId(),
                providerId,
                path,
                workspace.getId(),
                WorkspaceTestFixtures.connectionOf(workspace));
        jdbc.update("INSERT INTO gitlab.group_member (group_id, user_id, origin) VALUES (?, ?, 'DIRECT')", group, user);
        jdbc.update("""
                INSERT INTO gitlab.project (id, native_id, provider_id, group_id, path_with_namespace, archived)
                VALUES (?, ?, ?, ?, ?, false)
                """, project, nativeId(), providerId, group, path + "/source");
        jdbc.update(
                "INSERT INTO gitlab.project_member (project_id, user_id, origin) VALUES (?, ?, 'DIRECT')",
                project,
                user);
        jdbc.update("""
                INSERT INTO gitlab.milestone (id, native_id, provider_id, project_id, iid, title, state, creator_id)
                VALUES (?, ?, ?, ?, 1, ?, 'active', ?)
                """, milestone, nativeId(), providerId, project, words, user);
        jdbc.update("""
                INSERT INTO gitlab.issue (id, native_id, provider_id, project_id, iid, title, description, state,
                    author_id, closed_by_id)
                VALUES (?, ?, ?, ?, 1, 'An issue', ?, 'closed', ?, ?)
                """, issue, nativeId(), providerId, project, words, user, user);
        jdbc.update("INSERT INTO gitlab.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue, user);
        jdbc.update("""
                INSERT INTO gitlab.merge_request (id, native_id, provider_id, project_id, iid, title, description,
                    state, author_id, closed_by_id, merge_user_id)
                VALUES (?, ?, ?, ?, 1, 'A merge request', ?, 'merged', ?, ?, ?)
                """, change, nativeId(), providerId, project, words, user, user, user);
        jdbc.update(
                "INSERT INTO gitlab.merge_request_assignee (merge_request_id, user_id) VALUES (?, ?)", change, user);
        // The reviewer whom the person asked is someone else, so that each store has a row of its own.
        long reviewer = user();
        jdbc.update("INSERT INTO gitlab.reviewer (merge_request_id, user_id) VALUES (?, ?)", change, user);
        jdbc.update("""
                INSERT INTO gitlab.reviewer (merge_request_id, user_id, requested_by_id, requested_at)
                VALUES (?, ?, ?, now())
                """, change, reviewer, user);
        jdbc.update(
                "INSERT INTO gitlab.approval (id, merge_request_id, user_id, approved_at) VALUES (?, ?, ?, now())",
                id(),
                change,
                user);
        jdbc.update("""
                INSERT INTO gitlab.discussion (id, native_id, provider_id, merge_request_id, resolved, resolved_by_id)
                VALUES (?, ?, ?, ?, true, ?)
                """, discussion, "discussion-" + discussion, providerId, change, user);
        jdbc.update("""
                INSERT INTO gitlab.note (id, native_id, provider_id, merge_request_id, discussion_id, author_id, body)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id(), nativeId(), providerId, change, discussion, user, words);
        syncChange(change, user);
        return change;
    }

    private long id() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('public.tool_row_id_seq')", Long.class));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
