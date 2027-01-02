package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.ProviderErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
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
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    private Workspace workspace;
    private IdentityProvider provider;
    private long serverId;
    private long person;
    private long other;
    private long reviewer;
    private long authoredChange;
    private long otherChange;

    @BeforeEach
    void storeTheWorkOfTwoPeople(
            @Autowired WorkspaceRepository workspaces, @Autowired ConnectionRepository connections) {
        workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("data-" + UUID.randomUUID()), SERVER);
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        serverId = Objects.requireNonNull(provider.getId());
        person = user();
        other = user();
        reviewer = user();
        fixtureSql.write(rows -> {
            owners.ofWorkspaceJob(workspace.getId());
            authoredChange = store(person);
            otherChange = store(other);
        });
    }

    @Test
    void findsThePeopleAndCommitsOnlyOnTheRequestedChange(
            @Autowired WorkPeople people,
            @Autowired RecordedScmWork recorded,
            @Autowired TransactionTemplate transactions) {
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT project_id FROM gitlab.merge_request t WHERE t.id=?", Long.class, authoredChange));
        long commit = id();
        jdbc.update("""
                INSERT INTO git.commit (id,repository_id,sha,message,authored_at,committed_at,additions,deletions,
                    changed_files) VALUES (?,?,?,'Patch',now(),now(),1,0,1)
                """, commit, repository, "a".repeat(40));
        new GitActorRows(jdbc).add(commit, "AUTHOR", other, "Writer", "writer@example.org");
        jdbc.update(
                "INSERT INTO gitlab.merge_request_commit (merge_request_id,commit_id) VALUES (?,?)",
                authoredChange,
                commit);
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            var change = List.of(authoredChange);
            assertThat(recorded.peopleOn(change).get(authoredChange))
                    .containsExactlyInAnyOrder(person, other, reviewer);
            assertThat(people.itemsNaming(List.of(other))).contains(authoredChange);
            assertThat(people.changesWrittenBy(List.of(other))).containsExactly(authoredChange);
            assertThat(people.changesWrittenBy(List.of(person))).isEmpty();
            assertThat(recorded.withUnlinkedAuthors(change)).isEmpty();
            assertThat(recorded.repositoriesWithUnlinkedAuthors(List.of(repository, -1L)))
                    .containsExactly(-1L);
            assertThat(recorded.commitRepositoriesOf(new PersonScope(null, List.of(), List.of(other))))
                    .containsExactly(repository);
            new GitActorRows(jdbc).add(commit, "CO_AUTHOR", null, "Another writer", "another@example.org");
            assertThat(recorded.withUnlinkedAuthors(List.of(authoredChange, otherChange)))
                    .containsExactly(authoredChange);
            assertThat(recorded.repositoriesWithUnlinkedAuthors(List.of(repository)))
                    .containsExactly(repository);
        });
    }

    @Test
    void shouldFindExportAndEraseEachRowOfThePersonOnly(
            @Autowired TransactionTemplate transactions, @Autowired PersonDataRows operations) {
        var stores = OwnedStores.of(operations, personData);
        var erased = Objects.requireNonNull(transactions.execute(status -> {
            // As in production: a person and no workspace.
            owners.ofPerson(null, List.of(identityOf(person), identityOf(other)));
            assertThat(personData.named(List.of(person, other))).containsExactlyInAnyOrder(person, other);
            var selected = ProviderErasure.select(stores, person);
            selected.erase(Map.of(
                    "gitlab.merge_request", "work-" + person,
                    "gitlab.pipeline_job", "job-" + person,
                    "gitlab.pipeline_test_suite", "suite-" + person));
            return selected;
        }));
        var kept = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofPerson(null, List.of(identityOf(person), identityOf(other)));
            assertThat(personData.named(List.of(person, other))).containsExactly(other);
            erased.assertGone();
            return ProviderErasure.select(stores, other);
        }));
        for (String table : List.of("note", "milestone", "issue", "merge_request")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab." + table + " t WHERE t.id=? AND to_jsonb(t)::text LIKE ?",
                            Long.class,
                            erased.id("gitlab." + table),
                            "%words of " + person + ".%"))
                    .as("the text in %s", table)
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab." + table + " t WHERE t.id=? AND to_jsonb(t)::text LIKE ?",
                            Long.class,
                            kept.id("gitlab." + table),
                            "%words of " + other + ".%"))
                    .as("the text of the other person in %s", table)
                    .isEqualTo(1);
        }
        assertRedacted();
        syncChange(authoredChange, person);
        assertRedacted();
        assertThat(jdbc.queryForObject(
                        "SELECT source_branch FROM gitlab.merge_request t WHERE t.id = ?", String.class, otherChange))
                .isEqualTo("work-" + other);
        assertThat(jdbc.queryForObject(
                        "SELECT name FROM gitlab.pipeline_job WHERE merge_request_id = ?", String.class, otherChange))
                .isEqualTo("job-" + other);
        assertThat(jdbc.queryForObject(
                        "SELECT name FROM gitlab.pipeline_test_suite WHERE merge_request_id = ?",
                        String.class,
                        otherChange))
                .isEqualTo("suite-" + other);
    }

    /** Each update returns what it stored, so the sweep of restricted people cannot have cleared the name. */
    @Test
    void shouldNotNameAnErasedPersonAgainAsWhoClosedOrMergedTheWorkOfAnother() {
        jdbc.update("""
                INSERT INTO identity_restriction(id, server_id, provider_user_key, provider_team_id, kind)
                VALUES (?, ?, ?, '', 'ERASED')
                """, UUID.randomUUID(), serverId, identityOf(person).subject());
        String closeChange = "UPDATE gitlab.merge_request SET closed_by_id = ? WHERE id = ? RETURNING closed_by_id";
        String mergeChange = "UPDATE gitlab.merge_request SET merge_user_id = ? WHERE id = ? RETURNING merge_user_id";
        String closeIssue = """
                UPDATE gitlab.issue SET closed_by_id = ?
                WHERE project_id = (SELECT project_id FROM gitlab.merge_request WHERE id = ?) RETURNING closed_by_id
                """;

        for (String save : List.of(closeChange, mergeChange, closeIssue)) {
            assertThat(jdbc.queryForObject(save, Long.class, person, otherChange))
                    .as(save)
                    .isNull();
            assertThat(jdbc.queryForObject(save, Long.class, reviewer, otherChange))
                    .as(save)
                    .isEqualTo(reviewer);
        }
    }

    @Test
    void shouldShowAPersonOnlyTheGroupsThatHaveThemAsAMember(@Autowired TransactionTemplate transactions) {
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(null, List.of(identityOf(person)));
            assertThat(jdbc.queryForList(
                            "SELECT user_id FROM gitlab.group_member WHERE group_id IN (SELECT id FROM gitlab.\"group\")",
                            Long.class))
                    .containsExactly(person);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM gitlab.\"group\"", Long.class))
                    .isEqualTo(1);
        });
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(null, List.of(identityOf(reviewer)));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM gitlab.\"group\"", Long.class))
                    .as("a person in no group")
                    .isZero();
        });
    }

    private PersonIdentity identityOf(long user) {
        long nativeId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_number FROM provider_user WHERE id = ?", Long.class, user));
        return new PersonIdentity(serverId, Long.toString(nativeId), null);
    }

    private void assertRedacted() {
        assertThat(jdbc.queryForObject("""
                        SELECT source_branch IS NULL AND head_pipeline_path IS NULL AND tests_total IS NULL
                            AND NOT EXISTS (SELECT FROM gitlab.pipeline_job j WHERE j.merge_request_id = t.id)
                            AND NOT EXISTS (SELECT FROM gitlab.pipeline_test_suite s WHERE s.merge_request_id = t.id)
                        FROM gitlab.merge_request t WHERE t.id = ?
                        """, Boolean.class, authoredChange)).isTrue();
    }

    private void syncChange(long id, long user) {
        jdbc.update("""
                UPDATE gitlab.merge_request
                SET source_branch = ?, head_pipeline_sha = ?, head_pipeline_status = 'SUCCESS',
                    head_pipeline_path = '/project/-/pipelines/1', head_pipeline_complete = TRUE,
                    tests_total = 1, tests_passed = 1, tests_failed = 0, tests_skipped = 0,
                    tests_errors = 0, tests_partial = FALSE
                WHERE id = ?
                """, "work-" + user, "a".repeat(40), id);
        jdbc.update("""
                INSERT INTO gitlab.pipeline_job (merge_request_id, position, native_id, name, status)
                SELECT id, 0, 1, ?, 'SUCCESS' FROM gitlab.merge_request
                WHERE id = ? AND head_pipeline_path IS NOT NULL
                """, "job-" + user, id);
        jdbc.update("""
                INSERT INTO gitlab.pipeline_test_suite (merge_request_id, position, name, total, passed, failed, skipped, errors)
                SELECT id, 0, ?, 1, 1, 0, 0, 0 FROM gitlab.merge_request
                WHERE id = ? AND head_pipeline_path IS NOT NULL
                """, "suite-" + user, id);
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
                "INSERT INTO gitlab.\"group\" (id, native_id, server_id, full_path, workspace_id, connection_id) VALUES (?, ?, ?, ?, ?, ?)",
                group,
                nativeId(),
                serverId,
                path,
                workspace.getId(),
                WorkspaceTestFixtures.connectionOf(workspace));
        jdbc.update("INSERT INTO gitlab.group_member (group_id, user_id, origin) VALUES (?, ?, 'DIRECT')", group, user);
        jdbc.update("""
                INSERT INTO gitlab.project (id, native_id, server_id, group_id, path_with_namespace, archived)
                VALUES (?, ?, ?, ?, ?, false)
                """, project, nativeId(), serverId, group, path + "/source");
        jdbc.update(
                "INSERT INTO gitlab.project_member (project_id, user_id, origin) VALUES (?, ?, 'DIRECT')",
                project,
                user);
        jdbc.update("""
                INSERT INTO gitlab.milestone (id, native_id, server_id, project_id, iid, title, state, creator_id)
                VALUES (?, ?, ?, ?, 1, ?, 'active', ?)
                """, milestone, nativeId(), serverId, project, words, user);
        jdbc.update("""
                INSERT INTO gitlab.issue (id, native_id, server_id, project_id, iid, title, description, state,
                    author_id, closed_by_id)
                VALUES (?, ?, ?, ?, 1, 'An issue', ?, 'closed', ?, ?)
                """, issue, nativeId(), serverId, project, words, user, user);
        jdbc.update("INSERT INTO gitlab.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue, user);
        jdbc.update("""
                INSERT INTO gitlab.merge_request (id, native_id, server_id, project_id, iid, title, description,
                    state, author_id, closed_by_id, merge_user_id)
                VALUES (?, ?, ?, ?, 1, 'A merge request', ?, 'merged', ?, ?, ?)
                """, change, nativeId(), serverId, project, words, user, user, user);
        jdbc.update(
                "INSERT INTO gitlab.merge_request_assignee (merge_request_id, user_id) VALUES (?, ?)", change, user);
        // The reviewer whom the person asked is someone else, so that each store has a row of its own.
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
                INSERT INTO gitlab.discussion (id, native_id, server_id, merge_request_id, resolved, resolved_by_id)
                VALUES (?, ?, ?, ?, true, ?)
                """, discussion, "discussion-" + discussion, serverId, change, user);
        jdbc.update("""
                INSERT INTO gitlab.note (id, native_id, server_id, merge_request_id, discussion_id, author_id, body)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id(), nativeId(), serverId, change, discussion, user, words);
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
