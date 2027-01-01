package de.tum.cit.aet.hephaestus.work.integrations.github.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmPersonMirrorLookup;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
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
class GitHubPersonDataIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://github.com";

    @Autowired
    private GitHubPersonData personData;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private IdentityProvider provider;
    private long providerId;
    private long person;
    private long other;
    private long authoredChange;

    @BeforeEach
    void storeTheWorkOfTwoPeople() {
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)));
        providerId = Objects.requireNonNull(provider.getId());
        person = user();
        other = user();
        authoredChange = store(person);
        store(other);
    }

    @Test
    void findsThePeopleAndCommitsOnlyOnTheRequestedChange(
            @Autowired WorkPeople people,
            @Autowired RecordedScmWork recorded,
            @Autowired ScmPersonMirrorLookup names,
            @Autowired TransactionTemplate transactions) {
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT repository_id FROM github.pull_request WHERE id=?", Long.class, authoredChange));
        long commit = id();
        jdbc.update("""
                INSERT INTO git_commit (id,repository_id,sha,message,authored_at,committed_at,additions,deletions,
                    changed_files,author_id) VALUES (?,?,?,'Patch',now(),now(),1,0,1,?)
                """, commit, repository, "a".repeat(40), other);
        jdbc.update(
                "INSERT INTO github.pull_request_commit (pull_request_id,commit_id) VALUES (?,?)",
                authoredChange,
                commit);
        jdbc.update("""
                INSERT INTO commit_contributor (commit_id,user_id,role,name,email,ordinal)
                VALUES (?,?,'AUTHOR','  Patch Writer  ','writer@example.org',0)
                """, commit, other);
        transactions.executeWithoutResult(status -> {
            var change = List.of(authoredChange);
            var reviews = people.reviews(people.reviewsOf(change));
            assertThat(reviews.values()).singleElement().satisfies(review -> {
                assertThat(review.changeId()).isEqualTo(authoredChange);
                assertThat(review.authorErased()).isFalse();
            });
            assertThat(names.names(List.of(other))).contains("Patch Writer");
            assertThat(names.names(List.of(person))).doesNotContain("Patch Writer");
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
            assertThat(personData.named(List.of(person, other))).containsExactlyInAnyOrder(person, other);

            for (var store : personData.stores()) {
                var selection = store.select(scope);
                assertThat(selection.rows()).as(store.store()).hasSize(1);
                var exported = ((PersonDataCatalog.Store) store).export(selection, scope);
                assertThat(exported).as(store.store()).hasSize(1);
                if (store.store().equals("github.pull_request")) {
                    assertThat(exported.getFirst().toString()).contains("work-" + person, "check-" + person);
                }
                assertThat(store.erase(selection, scope)).as(store.store()).isEqualTo(1);
            }
        });
        transactions.executeWithoutResult(status -> {
            assertThat(personData.named(List.of(person, other))).containsExactly(other);
            for (var store : personData.stores()) {
                assertThat(store.left(scope).rows()).as(store.store()).isEmpty();
                assertThat(store.select(others).rows()).as(store.store()).hasSize(1);
            }
        });
        for (String table : List.of("comment", "review", "review_comment", "milestone", "issue", "pull_request")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM github." + table + " t WHERE to_jsonb(t)::text LIKE ?",
                            Long.class,
                            "%words of " + person + ".%"))
                    .as("the text in %s", table)
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM github." + table + " t WHERE to_jsonb(t)::text LIKE ?",
                            Long.class,
                            "%words of " + other + ".%"))
                    .as("the text of the other person in %s", table)
                    .isEqualTo(1);
        }
        assertRedacted();
        syncChange(authoredChange, person);
        assertRedacted();
        assertThat(jdbc.queryForObject(
                        "SELECT head_ref_name FROM github.pull_request WHERE author_id = ?", String.class, other))
                .isEqualTo("work-" + other);
    }

    private void assertRedacted() {
        assertThat(jdbc.queryForObject(
                        "SELECT head_ref_name IS NULL AND checks_runs IS NULL FROM github.pull_request WHERE id = ?",
                        Boolean.class,
                        authoredChange))
                .isTrue();
    }

    private void syncChange(long id, long user) {
        jdbc.update("""
                UPDATE github.pull_request
                SET head_ref_name = ?, checks_runs = jsonb_build_object('name', CAST(? AS text))
                WHERE id = ?
                """, "work-" + user, "check-" + user, id);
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
                "INSERT INTO github.organization (id, native_id, provider_id, login) VALUES (?, ?, ?, ?)",
                organization,
                nativeId(),
                providerId,
                "org-" + organization);
        jdbc.update(
                "INSERT INTO github.organization_member (organization_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                organization,
                user);
        jdbc.update(
                """
                INSERT INTO github.repository (id, native_id, provider_id, organization_id, name, name_with_owner,
                    html_url, visibility, is_archived, is_disabled, is_private)
                VALUES (?, ?, ?, ?, 'source', ?, ?, 'PUBLIC', false, false, false)
                """,
                repository,
                nativeId(),
                providerId,
                organization,
                "org-" + organization + "/source",
                SERVER + "/org-" + organization + "/source");
        jdbc.update(
                "INSERT INTO github.repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, 'WRITE')",
                repository,
                user);
        jdbc.update(
                "INSERT INTO github.team (id, native_id, provider_id, organization_id, name) VALUES (?, ?, ?, ?, 'Team')",
                team,
                nativeId(),
                providerId,
                organization);
        jdbc.update("INSERT INTO github.team_member (team_id, user_id, role) VALUES (?, ?, 'MEMBER')", team, user);
        jdbc.update("""
                INSERT INTO github.milestone (id, native_id, provider_id, repository_id, number, title, state,
                    creator_id)
                VALUES (?, ?, ?, ?, 1, ?, 'OPEN', ?)
                """, milestone, nativeId(), providerId, repository, words, user);
        jdbc.update("""
                INSERT INTO github.issue (id, native_id, provider_id, repository_id, number, title, body, state,
                    is_locked, author_id, closed_by_id)
                VALUES (?, ?, ?, ?, 1, 'An issue', ?, 'CLOSED', false, ?, ?)
                """, issue, nativeId(), providerId, repository, words, user, user);
        jdbc.update("INSERT INTO github.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue, user);
        jdbc.update("""
                INSERT INTO github.pull_request (id, native_id, provider_id, repository_id, number, title, body, state,
                    is_locked, author_id, closed_by_id, merged_by_id)
                VALUES (?, ?, ?, ?, 2, 'A pull request', ?, 'MERGED', false, ?, ?, ?)
                """, pull, nativeId(), providerId, repository, words, user, user, user);
        jdbc.update("INSERT INTO github.pull_request_assignee (pull_request_id, user_id) VALUES (?, ?)", pull, user);
        // The reviewer whom the person asked is someone else, so that each store has a row of its own.
        long reviewer = user();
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
                "INSERT INTO github.comment (id, native_id, provider_id, issue_id, author_id, body) VALUES (?, ?, ?, ?, ?, ?)",
                id(),
                nativeId(),
                providerId,
                issue,
                user,
                words);
        jdbc.update("""
                INSERT INTO github.review (id, native_id, provider_id, pull_request_id, author_id, state, body,
                    is_dismissed)
                VALUES (?, ?, ?, ?, ?, 'COMMENTED', ?, false)
                """, review, nativeId(), providerId, pull, user, words);
        jdbc.update("""
                INSERT INTO github.review_thread (id, native_id, provider_id, pull_request_id, state, resolved_by_id)
                VALUES (?, ?, ?, ?, 'RESOLVED', ?)
                """, thread, nativeId(), providerId, pull, user);
        jdbc.update("""
                INSERT INTO github.review_comment (id, native_id, provider_id, pull_request_id, review_id, thread_id,
                    author_id, body, line, original_line)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 1)
                """, id(), nativeId(), providerId, pull, review, thread, user, words);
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
