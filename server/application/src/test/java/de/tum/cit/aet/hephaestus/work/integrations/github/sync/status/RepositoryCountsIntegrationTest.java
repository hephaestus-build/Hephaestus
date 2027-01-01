package de.tum.cit.aet.hephaestus.work.integrations.github.sync.status;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCounts;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the stored rows of each repository add up to. */
class RepositoryCountsIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://github.com";

    @Autowired
    private RepositoryCounts counts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long providerId;

    @BeforeEach
    void findGitHub() {
        providerId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)))
                .getId());
    }

    @Test
    void shouldCountEachKindForItsRepositoryAndNothingOfDeletedWork() {
        long full = repository();
        long empty = repository();
        long issue = issue(full, 1);
        issue(full, 2);
        long change = pullRequest(full, 3);
        comment("issue_id", issue);
        comment("issue_id", issue);
        comment("pull_request_id", change);
        long review = review(change);
        for (int i = 0; i < 4; i++) line(change, review);
        long deletedIssue = issue(full, 4);
        comment("issue_id", deletedIssue);
        long deletedChange = pullRequest(full, 5);
        comment("pull_request_id", deletedChange);
        line(deletedChange, review(deletedChange));
        jdbc.update("UPDATE github.issue SET deleted_at = now() WHERE id = ?", deletedIssue);
        jdbc.update("UPDATE github.pull_request SET deleted_at = now() WHERE id = ?", deletedChange);

        assertThat(counts.of(List.of(full, empty)))
                .isEqualTo(Map.of(full, new ScmResourceCounts(2, 1, 3, 1, 4, 0), empty, ScmResourceCounts.empty()));
    }

    private long repository() {
        long id = id();
        String name = "counted-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO github.repository (id, native_id, provider_id, name, name_with_owner, html_url, visibility,
                    is_archived, is_disabled, is_private)
                VALUES (?, ?, ?, 'source', ?, ?, 'PRIVATE', false, false, true)
                """, id, nativeId(), providerId, name + "/source", SERVER + "/" + name + "/source");
        return id;
    }

    private long issue(long repository, int number) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.issue (id, native_id, provider_id, repository_id, number, title, state, is_locked,
                    created_at)
                VALUES (?, ?, ?, ?, ?, 'An issue', 'OPEN', false, now())
                """, id, nativeId(), providerId, repository, number);
        return id;
    }

    private long pullRequest(long repository, int number) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.pull_request (id, native_id, provider_id, repository_id, number, title, state,
                    is_locked, draft, merged, commits, changed_files, created_at)
                VALUES (?, ?, ?, ?, ?, 'A pull request', 'OPEN', false, false, false, 0, 0, now())
                """, id, nativeId(), providerId, repository, number);
        return id;
    }

    private void comment(String on, long workId) {
        jdbc.update(
                "INSERT INTO github.comment (id, native_id, provider_id, " + on
                        + ", body, created_at) VALUES (?, ?, ?, ?, 'A word.', now())",
                id(),
                nativeId(),
                providerId,
                workId);
    }

    private long review(long change) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.review (id, native_id, provider_id, pull_request_id, state, is_dismissed, submitted_at)
                VALUES (?, ?, ?, ?, 'COMMENTED', false, now())
                """, id, nativeId(), providerId, change);
        return id;
    }

    private void line(long change, long review) {
        long thread = id();
        jdbc.update("""
                INSERT INTO github.review_thread (id, native_id, provider_id, pull_request_id, state)
                VALUES (?, ?, ?, ?, 'UNRESOLVED')
                """, thread, nativeId(), providerId, change);
        jdbc.update("""
                INSERT INTO github.review_comment (id, native_id, provider_id, pull_request_id, review_id, thread_id,
                    body, line, original_line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'A word.', 1, 1, now())
                """, id(), nativeId(), providerId, change, review, thread);
    }

    private long id() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('public.tool_row_id_seq')", Long.class));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
