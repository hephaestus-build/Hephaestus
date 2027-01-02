package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ScmPersonMirrorLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.ProviderErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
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
class GitHubPersonDataIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://github.com";

    @Autowired
    private GitHubPersonData personData;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private IdentityProvider provider;
    private long serverId;
    private long person;
    private long other;
    private long reviewer;
    private long authoredChange;
    private long otherChange;

    @BeforeEach
    void storeTheWorkOfTwoPeople() {
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)));
        serverId = Objects.requireNonNull(provider.getId());
        person = user();
        other = user();
        reviewer = user();
        authoredChange = store(person);
        otherChange = store(other);
    }

    @Test
    void findsThePeopleAndCommitsOnlyOnTheRequestedChange(
            @Autowired WorkPeople people,
            @Autowired RecordedScmWork recorded,
            @Autowired ScmPersonMirrorLookup names,
            @Autowired TransactionTemplate transactions) {
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT repository_id FROM github.pull_request t WHERE t.id=?", Long.class, authoredChange));
        long commit = id();
        jdbc.update("""
                INSERT INTO git.commit (id,repository_id,sha,message,authored_at,committed_at,additions,deletions,
                    changed_files) VALUES (?,?,?,'Patch',now(),now(),1,0,1)
                """, commit, repository, "a".repeat(40));
        jdbc.update(
                "INSERT INTO github.pull_request_commit (pull_request_id,commit_id) VALUES (?,?)",
                authoredChange,
                commit);
        new GitActorRows(jdbc).add(commit, "AUTHOR", other, "  Patch Writer  ", "writer@example.org");
        transactions.executeWithoutResult(status -> {
            var change = List.of(authoredChange);
            var reviews = people.reviews(people.reviewsOf(change));
            assertThat(reviews.values()).singleElement().satisfies(review -> {
                assertThat(review.changeId()).isEqualTo(authoredChange);
                assertThat(review.authorErased()).isFalse();
            });
            assertThat(names.names(List.of(other))).contains("Patch Writer");
            assertThat(names.names(List.of(person))).doesNotContain("Patch Writer");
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
            assertThat(personData.named(List.of(person, other))).containsExactlyInAnyOrder(person, other);
            var selected = ProviderErasure.select(stores, person);
            selected.erase(Map.of(
                    "github.pull_request", "work-" + person,
                    "github.status_check_rollup_context", "check-" + person));
            return selected;
        }));
        var kept = Objects.requireNonNull(transactions.execute(status -> {
            assertThat(personData.named(List.of(person, other))).containsExactly(other);
            erased.assertGone();
            return ProviderErasure.select(stores, other);
        }));
        for (String table : List.of("comment", "review", "review_comment", "milestone", "issue", "pull_request")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM github." + table + " t WHERE t.id=? AND to_jsonb(t)::text LIKE ?",
                            Long.class,
                            erased.id("github." + table),
                            "%words of " + person + ".%"))
                    .as("the text in %s", table)
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM github." + table + " t WHERE t.id=? AND to_jsonb(t)::text LIKE ?",
                            Long.class,
                            kept.id("github." + table),
                            "%words of " + other + ".%"))
                    .as("the text of the other person in %s", table)
                    .isEqualTo(1);
        }
        assertRedacted();
        syncChange(authoredChange, person);
        assertRedacted();
        assertThat(jdbc.queryForObject(
                        "SELECT head_ref_name FROM github.pull_request t WHERE t.id = ?", String.class, otherChange))
                .isEqualTo("work-" + other);
        assertThat(jdbc.queryForObject(
                        "SELECT name FROM github.status_check_rollup_context WHERE pull_request_id = ?",
                        String.class,
                        otherChange))
                .isEqualTo("check-" + other);
    }

    /** An answer that read only these facts of the repository did not use the work of the person. */
    @Test
    void shouldNameTheItemsWithWordsOfThePersonAndTheCodeOnlyAfterACommit(
            @Autowired RecordedScmWork recorded, @Autowired TransactionTemplate transactions) {
        long workspace = id();
        jdbc.update("""
                INSERT INTO workspace(id,account_login,account_type,display_name,slug,status)
                VALUES (?,?,'ORG','Shown',?,'ACTIVE')
                """, workspace, "shown-" + workspace, "shown-" + workspace);
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT repository_id FROM github.pull_request WHERE id=?", Long.class, otherChange));
        long issue = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM github.issue WHERE repository_id=?", Long.class, repository));
        long repositoryItem = item(workspace, "github.repository", "repository", repository);
        long changeItem = item(workspace, "github.pull_request", "pull_request", otherChange);
        long issueItem = item(workspace, "github.issue", "issue", issue);
        var scope = new PersonScope(null, List.of(), List.of(person));
        assertThat(showing(recorded, transactions, workspace, scope)).isEmpty();
        assertThat(recorded.repositoryItem(workspace, changeItem)).contains(repositoryItem);
        assertThat(recorded.repositoryItem(workspace + 1, changeItem)).isEmpty();

        jdbc.update(
                "INSERT INTO github.comment (id,native_id,server_id,issue_id,author_id,body) VALUES (?,?,?,?,?,'Mine')",
                id(),
                nativeId(),
                serverId,
                issue,
                person);
        assertThat(showing(recorded, transactions, workspace, scope))
                .extracting(RecordedScmWork.Stored::itemId, RecordedScmWork.Stored::code)
                .as("only the issue with their comment")
                .containsExactly(tuple(issueItem, false));

        long commit = id();
        jdbc.update("""
                INSERT INTO git.commit (id,repository_id,sha,message,authored_at,committed_at,additions,deletions,
                    changed_files) VALUES (?,?,?,'Patch',now(),now(),1,0,1)
                """, commit, repository, "b".repeat(40));
        new GitActorRows(jdbc).add(commit, "AUTHOR", person, "Writer", "patch@example.org");
        assertThat(showing(recorded, transactions, workspace, scope))
                .extracting(RecordedScmWork.Stored::itemId, RecordedScmWork.Stored::code)
                .containsExactlyInAnyOrder(tuple(issueItem, false), tuple(repositoryItem, true));
    }

    /** The caller of the lookup has a transaction. */
    private static List<RecordedScmWork.Stored> showing(
            RecordedScmWork recorded, TransactionTemplate transactions, long workspace, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(_ -> recorded.showing(workspace, scope)));
    }

    private long item(long workspace, String kind, String table, long row) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id)"
                        + " SELECT ?,?,server_id,'GITHUB',native_id::text FROM github." + table
                        + " WHERE id=? RETURNING id",
                Long.class,
                workspace,
                kind,
                row));
    }

    private void assertRedacted() {
        assertThat(jdbc.queryForObject("""
                        SELECT head_ref_name IS NULL AND rollup_sha IS NULL AND NOT EXISTS (
                            SELECT FROM github.status_check_rollup_context c WHERE c.pull_request_id = t.id)
                        FROM github.pull_request t WHERE t.id = ?
                        """, Boolean.class, authoredChange)).isTrue();
    }

    private void syncChange(long id, long user) {
        jdbc.update("""
                UPDATE github.pull_request
                SET head_ref_name = ?, rollup_sha = ?, rollup_complete = TRUE, rollup_observed_at = now(),
                    rollup_awaiting_approval = FALSE
                WHERE id = ?
                """, "work-" + user, "a".repeat(40), id);
        jdbc.update("""
                INSERT INTO github.status_check_rollup_context (pull_request_id, position, kind, node_id, name, status)
                SELECT id, 0, 'CheckRun', 'CR_1', ?, 'queued' FROM github.pull_request
                WHERE id = ? AND rollup_sha IS NOT NULL
                """, "check-" + user, id);
    }

    private long user() {
        return Objects.requireNonNull(
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "person-" + UUID.randomUUID(), provider))
                        .getId());
    }

    /** One row for each store of {@link GitHubPersonData}. */
    private long store(long user) {
        String words = "words of " + user + ".";
        long organization = id();
        long repository = id();
        long team = id();
        long milestone = id();
        long issue = id();
        long pull = id();
        long review = id();
        long thread = id();
        jdbc.update(
                "INSERT INTO github.organization (id, native_id, server_id, login) VALUES (?, ?, ?, ?)",
                organization,
                nativeId(),
                serverId,
                "org-" + organization);
        jdbc.update(
                "INSERT INTO github.organization_member (organization_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                organization,
                user);
        jdbc.update(
                """
                INSERT INTO github.repository (id, native_id, server_id, organization_id, name, name_with_owner,
                    html_url, visibility, is_archived, is_disabled, is_private)
                VALUES (?, ?, ?, ?, 'source', ?, ?, 'PUBLIC', false, false, false)
                """,
                repository,
                nativeId(),
                serverId,
                organization,
                "org-" + organization + "/source",
                SERVER + "/org-" + organization + "/source");
        jdbc.update(
                "INSERT INTO github.repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, 'WRITE')",
                repository,
                user);
        jdbc.update(
                "INSERT INTO github.team (id, native_id, server_id, organization_id, name) VALUES (?, ?, ?, ?, 'Team')",
                team,
                nativeId(),
                serverId,
                organization);
        jdbc.update("INSERT INTO github.team_member (team_id, user_id, role) VALUES (?, ?, 'MEMBER')", team, user);
        jdbc.update("""
                INSERT INTO github.milestone (id, native_id, server_id, repository_id, number, title, state,
                    creator_id)
                VALUES (?, ?, ?, ?, 1, ?, 'OPEN', ?)
                """, milestone, nativeId(), serverId, repository, words, user);
        jdbc.update("""
                INSERT INTO github.issue (id, native_id, server_id, repository_id, number, title, body, state,
                    is_locked, author_id, closed_by_id)
                VALUES (?, ?, ?, ?, 1, 'An issue', ?, 'CLOSED', false, ?, ?)
                """, issue, nativeId(), serverId, repository, words, user, user);
        jdbc.update("INSERT INTO github.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue, user);
        jdbc.update("""
                INSERT INTO github.pull_request (id, native_id, server_id, repository_id, number, title, body, state,
                    is_locked, author_id, closed_by_id, merged_by_id)
                VALUES (?, ?, ?, ?, 2, 'A pull request', ?, 'MERGED', false, ?, ?, ?)
                """, pull, nativeId(), serverId, repository, words, user, user, user);
        jdbc.update("INSERT INTO github.pull_request_assignee (pull_request_id, user_id) VALUES (?, ?)", pull, user);
        // The reviewer whom the person asked is someone else, so that each store has a row of its own.
        jdbc.update("INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)", pull, user);
        jdbc.update("""
                INSERT INTO github.requested_reviewer (pull_request_id, user_id, requested_by_id, requested_at)
                VALUES (?, ?, ?, now())
                """, pull, reviewer, user);
        jdbc.update("""
                INSERT INTO github.requested_team (pull_request_id, team_id, requested_by_id, requested_at)
                VALUES (?, ?, ?, now())
                """, pull, team, user);
        jdbc.update(
                "INSERT INTO github.comment (id, native_id, server_id, issue_id, author_id, body) VALUES (?, ?, ?, ?, ?, ?)",
                id(),
                nativeId(),
                serverId,
                issue,
                user,
                words);
        jdbc.update("""
                INSERT INTO github.review (id, native_id, server_id, pull_request_id, author_id, state, body,
                    is_dismissed)
                VALUES (?, ?, ?, ?, ?, 'COMMENTED', ?, false)
                """, review, nativeId(), serverId, pull, user, words);
        jdbc.update("""
                INSERT INTO github.review_thread (id, native_id, server_id, pull_request_id, state, resolved_by_id)
                VALUES (?, ?, ?, ?, 'RESOLVED', ?)
                """, thread, nativeId(), serverId, pull, user);
        jdbc.update("""
                INSERT INTO github.review_comment (id, native_id, server_id, pull_request_id, review_id, thread_id,
                    author_id, body, line, original_line)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 1)
                """, id(), nativeId(), serverId, pull, review, thread, user, words);
        syncChange(pull, user);
        return pull;
    }

    private long id() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('public.tool_row_id_seq')", Long.class));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
