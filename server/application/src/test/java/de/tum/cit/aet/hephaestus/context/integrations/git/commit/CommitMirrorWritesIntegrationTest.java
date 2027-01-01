package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Commit sync and author resolution write these shared mirror rows with no bypass open. No request fails when one of
 * them is refused: the only signal is the tenancy violation metric and its log line.
 */
class CommitMirrorWritesIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Repository repository;
    private String email;

    @BeforeEach
    void repository() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        String name = "commits-" + UUID.randomUUID();
        var created = new Repository();
        created.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        created.setName(name);
        created.setNameWithOwner("commits/" + name);
        created.setHtmlUrl("https://github.com/commits/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setServerId(Objects.requireNonNull(provider.getId()));
        repository = repositories.save(created);
        email = name + "@example.com";
        assertThat(TenancyBypass.isActive()).isFalse();
    }

    @Test
    void shouldOnlyReplaceAnActorLinkWhenTheProviderIdentifiesTheActor() {
        String sha = sha();
        long stored = user();
        long confirmed = user();
        var match = observation(sha, stored, stored);
        var push = observation(sha, confirmed, null);
        var details = observation(sha, null, confirmed);

        match.storeEmailResolvedCommit(commits);
        assertActors(sha, stored, stored);
        push.storePush(commits, false, 1);
        assertActors(sha, confirmed, stored);
        details.storeProviderCommit(commits, 2, 1, 1);
        assertActors(sha, confirmed, confirmed);
        match.storeEmailResolvedCommit(commits);
        assertActors(sha, confirmed, confirmed);
        assertCounts(sha, 2, 1, 1);
        assertThat(commits.findGitDetailsCapturedShas(repository.getId(), List.of(sha)))
                .isEmpty();
        assertThat(commits.findByShaAndRepositoryId(sha, repository.getId())
                        .orElseThrow()
                        .getMessage())
                .isEmpty();
    }

    @Test
    void shouldPreserveProviderCountsAcrossLaterPushesAndFallbacks() {
        String sha = sha();
        var commit = observation(sha, null, null);
        commit.storeProviderCommit(commits, 120, 30, 4);

        commit.storePush(commits, false, 4);
        assertCounts(sha, 120, 30, 4);
        commit.storePush(commits, false, null);
        assertCounts(sha, 120, 30, 4);
        commit.storePush(commits, false, 0);
        assertCounts(sha, 120, 30, 4);
        commit.storePush(commits, true, 1);
        assertCounts(sha, 120, 30, 4);
    }

    @Test
    void shouldFillMissingCountsWhenThePushArrivesBeforeTheProviderSync() {
        String sha = sha();
        var commit = observation(sha, null, null);
        commit.storePush(commits, false, 4);
        assertCounts(sha, 0, 0, 4);

        commit.storeProviderCommit(commits, 120, 30, 4);
        assertCounts(sha, 120, 30, 4);
    }

    /** The push names one actor and one time, so both are guesses about the committer and the commit date. */
    @Test
    void shouldReplaceNoSyncedDetailWhenThePushArrivesAfterTheSync() {
        String sha = sha();
        var authored = Instant.parse("2026-01-01T10:00:00Z");
        var committed = Instant.parse("2026-01-02T10:00:00Z");
        detailed(sha, "Synced subject", "Synced body", authored, committed, "committer@example.com")
                .storeProviderCommit(commits, 12, 3, 4);

        detailed(sha, "(no message)", "Pushed body", Instant.EPOCH, Instant.EPOCH, "pusher@example.com")
                .storePush(commits, false, 9);

        assertThat(details(sha))
                .containsExactly(
                        "Synced subject", "Synced body", authored, committed, email, "committer@example.com", 4);
    }

    @Test
    void shouldKeepTheStoredUrlAndAuthorEmailWhenAPushNamesOthers() {
        String sha = sha();
        detailed(sha, "Subject", "Body", Instant.EPOCH, Instant.EPOCH, null).storeProviderCommit(commits, 1, 1, 1);

        new CommitObservation(
                        repository.getId(),
                        sha,
                        "Subject",
                        "Body",
                        "https://example.com/pushed",
                        Instant.EPOCH,
                        Instant.EPOCH,
                        new CommitObservation.Actor(null, "pusher@example.com"),
                        new CommitObservation.Actor(null, null))
                .storePush(commits, false, 1);

        var commit = commits.findByShaAndRepositoryId(sha, repository.getId()).orElseThrow();
        assertThat(commit.getHtmlUrl()).isEqualTo(repository.getHtmlUrl() + "/commit/" + sha);
        assertThat(commit.getAuthorEmail()).isEqualTo(email);
    }

    @Test
    void shouldKeepAnEmptySubjectAndZeroFilesThatGitCapturedBeforeAPush() {
        String sha = sha();
        var authored = Instant.parse("2026-01-01T10:00:00Z");
        var committed = Instant.parse("2026-01-02T10:00:00Z");
        detailed(sha, "", "Captured body", authored, committed, "committer@example.com")
                .storeGitCapture(commits, 0, 0, 0);

        detailed(sha, "Pushed subject", "Pushed body", Instant.EPOCH, Instant.EPOCH, "pusher@example.com")
                .storePush(commits, false, 9);

        assertThat(details(sha))
                .containsExactly("", "Captured body", authored, committed, email, "committer@example.com", 0);
        assertThat(commits.findGitDetailsCapturedShas(repository.getId(), List.of(sha)))
                .containsExactly(sha);
    }

    @Test
    void shouldFillEmptyDetailsFromAPushAndLetTheSyncReplaceThem() {
        String sha = sha();
        var pushed = Instant.parse("2026-01-01T10:00:00Z");
        var committed = Instant.parse("2026-01-02T10:00:00Z");
        new CommitObservation(
                        repository.getId(),
                        sha,
                        null,
                        null,
                        null,
                        pushed,
                        pushed,
                        new CommitObservation.Actor(null, null),
                        new CommitObservation.Actor(null, null))
                .storePush(commits, true, null);

        detailed(sha, "Pushed subject", "Pushed body", Instant.EPOCH, Instant.EPOCH, null)
                .storePush(commits, false, 2);
        assertThat(details(sha)).containsExactly("Pushed subject", "Pushed body", pushed, pushed, email, null, 2);

        detailed(sha, "Synced subject", "Synced body", pushed, committed, "committer@example.com")
                .storeProviderCommit(commits, 12, 3, 4);
        assertThat(details(sha))
                .containsExactly("Synced subject", "Synced body", pushed, committed, email, "committer@example.com", 4);
    }

    private CommitObservation detailed(
            String sha,
            String message,
            String body,
            Instant authoredAt,
            Instant committedAt,
            @Nullable String committerEmail) {
        return new CommitObservation(
                repository.getId(),
                sha,
                message,
                body,
                repository.getHtmlUrl() + "/commit/" + sha,
                authoredAt,
                committedAt,
                new CommitObservation.Actor(null, email),
                new CommitObservation.Actor(null, committerEmail));
    }

    private List<@Nullable Object> details(String sha) {
        var commit = commits.findByShaAndRepositoryId(sha, repository.getId()).orElseThrow();
        return Arrays.asList(
                commit.getMessage(),
                commit.getMessageBody(),
                commit.getAuthoredAt(),
                commit.getCommittedAt(),
                commit.getAuthorEmail(),
                commit.getCommitterEmail(),
                commit.getChangedFiles());
    }

    private void assertCounts(String sha, int additions, int deletions, int files) {
        assertThat(jdbc.queryForMap(
                        "SELECT additions, deletions, changed_files FROM git_commit WHERE repository_id = ? AND sha = ?",
                        repository.getId(),
                        sha))
                .containsEntry("additions", additions)
                .containsEntry("deletions", deletions)
                .containsEntry("changed_files", files);
    }

    private CommitObservation observation(String sha, @Nullable Long author, @Nullable Long committer) {
        return new CommitObservation(
                repository.getId(),
                sha,
                null,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                new CommitObservation.Actor(author, email),
                new CommitObservation.Actor(committer, email));
    }

    private void assertActors(String sha, long author, long committer) {
        assertThat(jdbc.queryForMap(
                        "SELECT author_id, committer_id FROM git_commit WHERE repository_id = ? AND sha = ?",
                        repository.getId(),
                        sha))
                .containsEntry("author_id", author)
                .containsEntry("committer_id", committer);
    }

    @Test
    void shouldStoreTheAuthorWhenTheEmailResolvesWithNoBypassOpen() {
        long commitId = commit(sha());
        long userId = user();

        assertThat(commits.bulkUpdateAuthorIdByEmail(email, repository.getId(), userId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT author_id FROM git_commit WHERE id = ?", Long.class, commitId))
                .isEqualTo(userId);
    }

    @Test
    void shouldStoreTheCommitterWhenTheEmailResolvesWithNoBypassOpen() {
        long commitId = commit(sha());
        long userId = user();

        assertThat(commits.bulkUpdateCommitterIdByEmail(email, repository.getId(), userId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT committer_id FROM git_commit WHERE id = ?", Long.class, commitId))
                .isEqualTo(userId);
    }

    @Test
    void shouldStoreParentMetadataWhenNoBypassIsOpen() {
        String sha = sha();
        long commitId = commit(sha);

        assertThat(commits.updateParentMetadataBySha(repository.getId(), sha, 2, "a,b"))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT parent_count FROM git_commit WHERE id = ?", Integer.class, commitId))
                .isEqualTo(2);
    }

    @Test
    void shouldLinkContributorsWhenTheirEmailResolvesWithNoBypassOpen() {
        long commitId = commit(sha());
        long userId = user();
        jdbc.update(
                "INSERT INTO commit_contributor (commit_id, role, name, email, ordinal) VALUES (?, 'AUTHOR', 'A', ?, 0)",
                commitId,
                email);

        assertThat(contributors.backfillUserIdByEmail(email, repository.getId(), userId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT user_id FROM commit_contributor WHERE commit_id = ?", Long.class, commitId))
                .isEqualTo(userId);
    }

    @Test
    void shouldRefreshTheMirrorRowFromItsSnapshotWhenNoBypassIsOpen() {
        String renamed = repository.getNameWithOwner() + "-renamed";

        boolean recorded = observations
                .observe(
                        RepositoryObservationStore.providerEvent(
                                repository.getServerId(), repository.getNativeId(), observations.databaseTime()),
                        new RepositoryObservationStore.Observation(
                                RepositoryObservationStore.Kind.PRIVATE,
                                Repository.Visibility.PRIVATE,
                                RepositoryObservationStore.path(
                                        renamed, repository.getName() + "-renamed", "https://github.com/" + renamed),
                                false))
                .applied();

        assertThat(recorded).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT name_with_owner FROM github.repository WHERE id = ?", String.class, repository.getId()))
                .isEqualTo(renamed);
    }

    private long user() {
        String login = "commits-" + UUID.randomUUID();
        var user = new ProviderUser();
        user.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://github.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setServerId(repository.getServerId());
        return Objects.requireNonNull(users.save(user).getId());
    }

    private static String sha() {
        return UUID.randomUUID().toString().replace("-", "") + "00000000";
    }

    private long commit(String sha) {
        Instant now = Instant.now();
        commits.upsertCommit(
                sha,
                "Work",
                null,
                repository.getHtmlUrl() + "/commit/" + sha,
                now,
                now,
                0,
                0,
                0,
                now,
                repository.getId(),
                null,
                null,
                email,
                email,
                null,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId());
    }
}
