package de.tum.cit.aet.hephaestus.context.integrations.git.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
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
    private static final long COMMIT_ID = 961_890_010L;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private CommitAuthorResolver resolver;

    @Autowired
    private GitActors contributors;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private ErasedCommitActors erasedActors;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long provider;
    private long erasedUser;
    private long liveUser;
    private long repository;

    @BeforeEach
    void erasedAndLivePeople() {
        databaseTestUtils.cleanDatabase();
        var gitHub = IdentityProviderFixtures.gitHub(providers);
        provider = Objects.requireNonNull(gitHub.getId());
        erasedUser = user(ERASED_NATIVE_ID, "erased-person");
        liveUser = user(LIVE_NATIVE_ID, "live-person");
        fixtureRows.update("UPDATE provider_user SET login = 'erased:' || id, email = NULL WHERE id = ?", erasedUser);
        restrict(provider, ERASED_NATIVE_ID);
        repository = StoredWorkFixtures.place(jdbc, gitHub, "erasure/commits", 961_890_002L, "PUBLIC")
                .id();
        new SchemaRowSeeder(fixtureRows).insert("git.commit", Map.of("id", COMMIT_ID, "repository_id", repository));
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

    /** Enrichment names contributors by native ID; the writer removes the erased person's details. */
    @Test
    void shouldStoreNoContributorRowForAnErasedPersonAndKeepTheLiveOne() {
        contributors.upsertContributorByNativeUserId(
                COMMIT_ID, ERASED_NATIVE_ID, "AUTHOR", "Erased Person", "erased@example.com", 0);
        contributors.upsertContributorByNativeUserId(
                COMMIT_ID, LIVE_NATIVE_ID, "COMMITTER", "Live Person", "live@example.com", 0);

        assertThat(count(
                        "SELECT count(*) FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND a.email=?",
                        "erased@example.com"))
                .as("no row for the erased person, linked or not")
                .isZero();
        assertThat(count(
                        "SELECT count(*) FROM git.commit_actor ca JOIN git.actor_account l ON l.actor_id=ca.actor_id WHERE ca.commit_id=? AND l.user_id="
                                + liveUser,
                        null))
                .as("the live person's row")
                .isEqualTo(1L);
    }

    @Test
    void shouldClearAnErasedAuthorAndCommitterOnInsertAndKeepALiveOne() {
        var actors = new GitActorRows(fixtureRows);
        for (boolean author : List.of(true, false)) {
            String sha = (author ? "c" : "d").repeat(40);
            var gone = new CommitObservation.Actor(erasedUser, "gone@example.test");
            var live = new CommitObservation.Actor(liveUser, "here@example.test");
            new CommitObservation(
                            repository,
                            sha,
                            "Work",
                            null,
                            Instant.EPOCH,
                            Instant.EPOCH,
                            author ? gone : live,
                            author ? live : gone)
                    .storeProviderCommit(commits, 0, 0, 0);
            long id = Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository)
                    .orElseThrow()
                    .getId());
            assertThat(actors.account(id, author ? "AUTHOR" : "COMMITTER")).isNull();
            assertThat(actors.account(id, author ? "COMMITTER" : "AUTHOR")).isEqualTo(liveUser);
            assertThat(actors.emailsOf(id)).containsExactly("here@example.test");
        }
    }

    @Test
    void shouldKeepAnErasedAuthorOffAnExistingCommitWhenAPushArrives() {
        String sha = "a".repeat(40);
        var unknown = new CommitObservation.Actor(null, null);
        new CommitObservation(repository, sha, "Stored", null, Instant.EPOCH, Instant.EPOCH, unknown, unknown)
                .storeProviderCommit(commits, 0, 0, 0);

        new CommitObservation(
                        repository,
                        sha,
                        "Pushed",
                        null,
                        Instant.EPOCH,
                        Instant.EPOCH,
                        new CommitObservation.Actor(erasedUser, null),
                        new CommitObservation.Actor(liveUser, null))
                .storePush(commits, false, 1);

        long id = Objects.requireNonNull(
                commits.findByShaAndRepositoryId(sha, repository).orElseThrow().getId());
        var actors = new GitActorRows(fixtureRows);
        assertThat(actors.account(id, "AUTHOR")).isNull();
        assertThat(actors.account(id, "COMMITTER")).isEqualTo(liveUser);
        assertThat(fixtureRows.queryForObject("SELECT message FROM git.commit WHERE id=?", String.class, id))
                .isEmpty();
    }

    @Test
    void shouldRecordNoLinkToAnErasedAccountWhenTheProviderCorrectsIt() {
        contributors.upsertContributorByNativeUserId(COMMIT_ID, LIVE_NATIVE_ID, "AUTHOR", "One", "one@example.org", 0);
        contributors.upsertContributorByNativeUserId(
                COMMIT_ID, ERASED_NATIVE_ID, "AUTHOR", "One", "one@example.org", 0);
        assertThat(new GitActorRows(fixtureRows).account(COMMIT_ID, "AUTHOR")).isNull();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM git.actor_account WHERE user_id=?", Long.class, erasedUser))
                .isZero();
    }

    /** A resolver that returned an erased person's id cannot link them: the statement checks when it runs. */
    @Test
    void shouldLinkNoCommitToAnErasedPersonByEmailAndStillLinkALivePerson() {
        String shared = "shared@example.com";
        contributors.upsertContributor(COMMIT_ID, null, "AUTHOR", "One", shared, 0);
        contributors.upsertContributor(COMMIT_ID, null, "COMMITTER", "Two", shared, 0);
        contributors.upsertContributor(COMMIT_ID, null, "CO_AUTHOR", "Three", shared, 1);
        assertThat(contributors.backfillUserIdByEmail(shared, repository, erasedUser))
                .isZero();
        assertThat(contributors.backfillUserIdByEmail(shared, repository, null)).isZero();
        assertThat(contributors.backfillUserIdByEmail(shared, repository, liveUser))
                .isEqualTo(3);
    }

    @Test
    void shouldTreatTheSameNativeIdOnAnotherProviderAsSomeoneElse() {
        IdentityProvider enterprise = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://ghe.erasure.example"));
        restrict(Objects.requireNonNull(enterprise.getId()), LIVE_NATIVE_ID);

        assertThat(erasedActors.erased(COMMIT_ID, ERASED_NATIVE_ID, null, false))
                .isTrue();
        assertThat(erasedActors.erased(COMMIT_ID, null, ERASED_NATIVE_ID + "+erased@users.noreply.github.com", false))
                .as("an actor without an account, named by its noreply address")
                .isTrue();
        assertThat(erasedActors.erased(COMMIT_ID, LIVE_NATIVE_ID, null, false))
                .as("restricted only on another provider")
                .isFalse();
    }

    /** Enrichment writes commit text only under this hold, which an erasure waits for. */
    @Test
    void shouldHoldLiveActorsForTheTextWriteAndRefuseWhenOneIsErased() {
        var transaction = new TransactionTemplate(transactionManager);

        Boolean live = transaction.execute(status -> erasedActors.holdNoneErased(COMMIT_ID, List.of(LIVE_NATIVE_ID)));
        Boolean withErased = transaction.execute(
                status -> erasedActors.holdNoneErased(COMMIT_ID, List.of(LIVE_NATIVE_ID, ERASED_NATIVE_ID)));

        assertThat(live).isTrue();
        assertThat(withErased).isFalse();
    }

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                login));
    }

    private void restrict(long serverId, long nativeId) {
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                serverId,
                Long.toString(nativeId));
    }

    private long count(String sql, @Nullable String email) {
        return Objects.requireNonNull(
                email == null
                        ? fixtureRows.queryForObject(sql, Long.class, COMMIT_ID)
                        : fixtureRows.queryForObject(sql, Long.class, COMMIT_ID, email));
    }
}
