package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class CommitDetailsCheckpointIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private CommitRepository commits;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Test
    void shouldDistinguishCapturedEmptyCommitsFromUnenrichedStubsWithinEachRepository() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Place first = repository(provider, 71001L, "first");
        Place second = repository(provider, 71002L, "second");
        String empty = "a".repeat(40);
        String stub = "b".repeat(40);
        upsert(first, empty, "Empty commit", null);
        upsert(first, stub, "Empty commit", null);
        upsert(second, empty, "Empty commit", null);
        assertThat(commits.findGitDetailsCapturedShas(first.id(), List.of(empty, stub)))
                .isEmpty();

        upsert(first, empty, "Empty commit", Instant.now());

        assertThat(commits.findGitDetailsCapturedShas(first.id(), List.of(empty, stub)))
                .containsExactly(empty);
        assertThat(commits.findGitDetailsCapturedShas(second.id(), List.of(empty)))
                .isEmpty();
    }

    @Test
    void shouldKeepWhatNativeGitCapturedWhenALesserSourceUpsertsTheSameCommit() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Place repository = repository(provider, 71003L, "guarded");
        String sha = "c".repeat(40);
        Instant captured = Instant.parse("2024-01-15T10:00:00Z");
        Instant authored = Instant.parse("2024-01-14T09:00:00Z");
        commits.upsertCommit(
                new CommitObservation(
                        repository.id(),
                        sha,
                        "Native subject",
                        null,
                        authored,
                        authored,
                        new CommitObservation.Actor(null, "author@example.com"),
                        new CommitObservation.Actor(null, "author@example.com")),
                3,
                1,
                2,
                captured,
                true,
                false);

        upsert(repository, sha, "Webhook subject", null);

        Commit commit = commits.findByShaAndRepositoryId(sha, repository.id()).orElseThrow();
        assertThat(commit.getMessage()).isEqualTo("Native subject");
        assertThat(commit.getAuthoredAt()).isEqualTo(authored);
        assertThat(commit.getCommittedAt()).isEqualTo(authored);
        assertThat(commit.getAdditions()).isEqualTo(3);
        assertThat(commit.getGitDetailsCapturedAt()).isEqualTo(captured);
    }

    @Test
    void shouldReplaceOnlyTheNamedCommitsFileChangesThroughAnUncorrelatedDelete() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Place first = repository(provider, 71004L, "replaced");
        Place second = repository(provider, 71005L, "neighbour");
        String sha = "d".repeat(40);
        String other = "e".repeat(40);
        upsert(first, sha, "Target", null);
        upsert(first, other, "Same repository", null);
        upsert(second, sha, "Same SHA", null);
        long target = commitId(first, sha);
        long sameRepository = commitId(first, other);
        long sameSha = commitId(second, sha);
        for (long commit : List.of(target, sameRepository, sameSha)) {
            addFileChange(commit, "README.md");
        }

        List<String> deletes = capturedSql(() -> commits.deleteFileChanges(first.id(), sha)).stream()
                .filter(sql -> sql.toLowerCase(Locale.ROOT).contains("delete from git.commit_file"))
                .toList();
        addFileChange(target, "CHANGELOG.md");
        commits.deleteFileChanges(first.id(), sha);
        addFileChange(target, "CHANGELOG.md");

        assertThat(fileNames(target)).containsExactly("CHANGELOG.md");
        assertThat(fileNames(sameRepository)).containsExactly("README.md");
        assertThat(fileNames(sameSha)).containsExactly("README.md");
        assertThat(deletes).hasSize(1);
        String plan = String.join(
                "\n", fixtureRows.queryForList("EXPLAIN " + deletes.getFirst(), String.class, first.id(), sha));
        // PostgreSQL finds the commit once and reads its files by index. Row security adds the sub-plans.
        assertThat(plan)
                .containsOnlyOnce("InitPlan expr_1\n")
                .contains(
                        "Index Scan using idx_commit_file_change_commit_id",
                        "Index Cond: (commit_id = (InitPlan expr_1).col1)");
    }

    private long commitId(Place repository, String sha) {
        return commits.findByShaAndRepositoryId(sha, repository.id())
                .orElseThrow()
                .getId();
    }

    private void addFileChange(long commitId, String filename) {
        fixtureRows.update(
                "INSERT INTO git.commit_file (filename, change_type, additions, deletions, changes, commit_id) "
                        + "VALUES (?, 'MODIFIED', 1, 0, 1, ?)",
                filename,
                commitId);
    }

    private List<String> fileNames(long commitId) {
        return fixtureRows
                .queryForList(
                        "SELECT filename FROM git.commit_file WHERE commit_id = ? ORDER BY id", String.class, commitId)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static List<String> capturedSql(Runnable work) {
        var logger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level level = logger.getLevel();
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        logger.setLevel(Level.DEBUG);
        try {
            work.run();
        } finally {
            logger.setLevel(level);
            logger.detachAppender(events);
            events.stop();
        }
        return events.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private Place repository(IdentityProvider provider, long nativeId, String name) {
        return StoredWorkFixtures.place(jdbc, provider, "checkpoint/" + name, nativeId, "PRIVATE");
    }

    private void upsert(Place repository, String sha, String message, @Nullable Instant capturedAt) {
        Instant now = Instant.now();
        commits.upsertCommit(
                new CommitObservation(
                        repository.id(),
                        sha,
                        message,
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(null, "author@example.com"),
                        new CommitObservation.Actor(null, "author@example.com")),
                0,
                0,
                0,
                capturedAt == null ? now : capturedAt,
                capturedAt != null,
                false);
    }
}
