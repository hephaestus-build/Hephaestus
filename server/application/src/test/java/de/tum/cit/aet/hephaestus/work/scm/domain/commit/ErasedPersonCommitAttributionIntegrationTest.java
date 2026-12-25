package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Commit processing attributes no work to an erased person again (#6189). The erasure is reproduced as it leaves the
 * rows: an ERASED restriction and the mirror row's tombstone, which keeps its native ID. Each case also writes for a
 * live person, whose link stays.
 */
class ErasedPersonCommitAttributionIntegrationTest extends BaseIntegrationTest {
    private static final long ERASED_NATIVE_ID = 961_890_003L;
    private static final long LIVE_NATIVE_ID = 961_890_004L;

    private final long commitId = Unique.id();

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private CommitAuthorResolver resolver;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private ErasedCommitActors erasedActors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long provider;
    private long erasedUser;
    private long liveUser;
    private long repository;

    @BeforeEach
    void erasedAndLivePeople() {
        provider = Objects.requireNonNull(IdentityProviderFixtures.provider(
                        providers, IdentityProviderType.GITHUB, "https://" + Unique.name("github") + ".example.test")
                .getId());
        erasedUser = user(ERASED_NATIVE_ID, "erased-person");
        liveUser = user(LIVE_NATIVE_ID, "live-person");
        jdbc.update("UPDATE \"user\" SET login = 'erased:' || id, email = NULL WHERE id = ?", erasedUser);
        restrict(provider, ERASED_NATIVE_ID);
        repository = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,pushed_at,visibility)
                VALUES (961890002,?,'repo','erasure/commits',false,false,false,'https://example.com/repo',now(),'PUBLIC')
                RETURNING id
                """, Long.class, provider));
        new SchemaRowSeeder(jdbc).insert("git_commit", Map.of("id", commitId, "repository_id", repository));
    }

    /** GitHub's noreply address names the person's native ID, which the tombstone keeps. */
    @Test
    void shouldResolveNoEmailToAnErasedPersonAndStillResolveALivePerson() {
        assertThat(resolver.resolveByEmail(
                        ERASED_NATIVE_ID + "+erased@users.noreply.github.com", provider, IdentityProviderType.GITHUB))
                .as("the erased person's noreply address names nobody")
                .isNull();
        assertThat(resolver.resolveByEmail(
                        LIVE_NATIVE_ID + "+live@users.noreply.github.com", provider, IdentityProviderType.GITHUB))
                .as("a live person's noreply address still resolves")
                .isEqualTo(liveUser);
    }

    /** Enrichment names contributors by native ID; the trigger refuses the erased person's row. */
    @Test
    void shouldStoreNoContributorRowForAnErasedPersonAndKeepTheLiveOne() {
        contributors.upsertContributorByNativeUserId(
                commitId, ERASED_NATIVE_ID, "AUTHOR", "Erased Person", "erased@example.com", 0);
        contributors.upsertContributorByNativeUserId(
                commitId, LIVE_NATIVE_ID, "COMMITTER", "Live Person", "live@example.com", 0);

        assertThat(count(
                        "SELECT count(*) FROM commit_contributor WHERE commit_id = ? AND email = ?",
                        "erased@example.com"))
                .as("no row for the erased person, linked or not")
                .isZero();
        assertThat(count("SELECT count(*) FROM commit_contributor WHERE commit_id = ? AND user_id = " + liveUser, null))
                .as("the live person's row")
                .isEqualTo(1L);
    }

    @Test
    void shouldClearAnErasedAuthorAndCommitterOnInsertAndKeepALiveOne() {
        long first = Unique.id();
        long second = Unique.id();
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git_commit",
                        Map.of(
                                "id", first,
                                "repository_id", repository,
                                "author_id", erasedUser,
                                "committer_id", liveUser));

        Map<String, @Nullable Object> row =
                jdbc.queryForMap("SELECT author_id, committer_id FROM git_commit WHERE id = ?", first);
        assertThat(row).containsEntry("author_id", null).containsEntry("committer_id", liveUser);

        new SchemaRowSeeder(jdbc)
                .insert(
                        "git_commit",
                        Map.of(
                                "id", second,
                                "repository_id", repository,
                                "author_id", liveUser,
                                "committer_id", erasedUser));

        Map<String, @Nullable Object> swapped =
                jdbc.queryForMap("SELECT author_id, committer_id FROM git_commit WHERE id = ?", second);
        assertThat(swapped).containsEntry("author_id", liveUser).containsEntry("committer_id", null);
    }

    @Test
    void shouldKeepAnErasedAuthorOffAnExistingCommitWhenAPushArrives() {
        String sha = "a".repeat(40);
        var unknown = new CommitObservation.Actor(null, null);
        new CommitObservation(repository, sha, "Stored", null, null, Instant.EPOCH, Instant.EPOCH, unknown, unknown)
                .storeProviderCommit(commits, 0, 0, 0);

        new CommitObservation(
                        repository,
                        sha,
                        "Pushed",
                        null,
                        null,
                        Instant.EPOCH,
                        Instant.EPOCH,
                        new CommitObservation.Actor(erasedUser, null),
                        new CommitObservation.Actor(liveUser, null))
                .storePush(commits, false, 1);

        assertThat(jdbc.queryForMap(
                        "SELECT author_id, committer_id, message FROM git_commit WHERE repository_id=? AND sha=?",
                        repository,
                        sha))
                .containsEntry("author_id", null)
                .containsEntry("committer_id", liveUser)
                .as("a push that names the erased author also takes the message that they wrote")
                .containsEntry("message", "");
    }

    @Test
    void shouldKeepALinkCorrectionAuditRowWithoutTheErasedPerson() {
        jdbc.update(
                "INSERT INTO commit_identity_change(target, row_id, old_user_id, new_user_id, outcome, changed_at)"
                        + " VALUES ('git_commit.author_id', ?, ?, ?, 'MOVED', ?)",
                commitId,
                erasedUser,
                liveUser,
                Timestamp.from(Instant.now()));

        Map<String, @Nullable Object> row = jdbc.queryForMap(
                "SELECT old_user_id, new_user_id FROM commit_identity_change WHERE row_id = ?", commitId);
        assertThat(row).containsEntry("old_user_id", null).containsEntry("new_user_id", liveUser);
    }

    /** A resolver that returned an erased person's id cannot link them: the statement checks when it runs. */
    @Test
    void shouldLinkNoCommitToAnErasedPersonByEmailAndStillLinkALivePerson() {
        jdbc.update("UPDATE git_commit SET author_email = 'shared@example.com' WHERE id = ?", commitId);

        assertThat(commits.bulkUpdateAuthorIdByEmail("shared@example.com", repository, erasedUser))
                .isZero();
        assertThat(commits.bulkUpdateAuthorIdByEmail("shared@example.com", repository, null))
                .as("a NULL id keeps its existing meaning")
                .isEqualTo(1);
        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ?", commitId);
        assertThat(commits.bulkUpdateAuthorIdByEmail("shared@example.com", repository, liveUser))
                .isEqualTo(1);
    }

    /** The other four email statements check the person the same way. */
    @Test
    void shouldLinkNoCommitterOrContributorToAnErasedPersonByEmailAndStillLinkALivePerson() {
        String shared = "shared@example.com";
        jdbc.update(
                "UPDATE git_commit SET author_email = ?, committer_email = ? WHERE id = ?", shared, shared, commitId);
        contributors.upsertContributorByNativeUserId(commitId, 961_890_099L, "AUTHOR", "Shared", shared, 0);

        assertThat(commits.bulkUpdateCommitterIdByEmail(shared, repository, erasedUser))
                .isZero();
        assertThat(commits.bulkUpdateAuthorIdFromStoredEmail(shared, repository, erasedUser))
                .isZero();
        assertThat(commits.bulkUpdateCommitterIdFromStoredEmail(shared, repository, erasedUser))
                .isZero();
        assertThat(contributors.backfillUserIdByEmail(shared, repository, erasedUser))
                .isZero();

        assertThat(commits.bulkUpdateCommitterIdByEmail(shared, repository, null))
                .as("a NULL id keeps its existing meaning")
                .isEqualTo(1);
        assertThat(contributors.backfillUserIdByEmail(shared, repository, null))
                .as("a NULL id keeps its existing meaning")
                .isEqualTo(1);

        assertThat(commits.bulkUpdateCommitterIdByEmail(shared, repository, liveUser))
                .isEqualTo(1);
        jdbc.update("UPDATE git_commit SET committer_id = NULL WHERE id = ?", commitId);
        assertThat(commits.bulkUpdateAuthorIdFromStoredEmail(shared, repository, liveUser))
                .isEqualTo(1);
        assertThat(commits.bulkUpdateCommitterIdFromStoredEmail(shared, repository, liveUser))
                .isEqualTo(1);
        assertThat(contributors.backfillUserIdByEmail(shared, repository, liveUser))
                .isEqualTo(1);
    }

    @Test
    void shouldTreatTheSameNativeIdOnAnotherProviderAsSomeoneElse() {
        IdentityProvider enterprise = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITHUB, "https://" + Unique.name("ghe") + ".example.test");
        restrict(Objects.requireNonNull(enterprise.getId()), LIVE_NATIVE_ID);

        assertThat(erasedActors.erased(commitId, ERASED_NATIVE_ID, null, false)).isTrue();
        assertThat(erasedActors.erased(commitId, null, ERASED_NATIVE_ID + "+erased@users.noreply.github.com", false))
                .as("an actor without an account, named by its noreply address")
                .isTrue();
        assertThat(erasedActors.erased(commitId, LIVE_NATIVE_ID, null, false))
                .as("restricted only on another provider")
                .isFalse();
    }

    /** Enrichment writes commit text only under this hold, which an erasure waits for. */
    @Test
    void shouldHoldLiveActorsForTheTextWriteAndRefuseWhenOneIsErased() {
        var transaction = new TransactionTemplate(transactionManager);

        Boolean live = transaction.execute(status -> erasedActors.holdNoneErased(commitId, List.of(LIVE_NATIVE_ID)));
        Boolean withErased = transaction.execute(
                status -> erasedActors.holdNoneErased(commitId, List.of(LIVE_NATIVE_ID, ERASED_NATIVE_ID)));

        assertThat(live).isTrue();
        assertThat(withErased).isFalse();
    }

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                login));
    }

    private void restrict(long providerId, long nativeId) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                providerId,
                Long.toString(nativeId));
    }

    private long count(String sql, @Nullable String email) {
        return Objects.requireNonNull(
                email == null
                        ? jdbc.queryForObject(sql, Long.class, commitId)
                        : jdbc.queryForObject(sql, Long.class, commitId, email));
    }
}
