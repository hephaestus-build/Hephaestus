package de.tum.cit.aet.hephaestus.context.queries.activity;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class CommitIdentityErasureRaceIntegrationTest extends BaseIntegrationTest {
    private static final String EMAIL = "author@example.com";
    private static final Instant AT = Instant.parse("2025-01-03T10:11:12Z");

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private CommitIdentityResolutionService service;

    @Autowired
    private CommitErasure erasure;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private PersonRemovals removals;

    private long serverId;
    private long repositoryId;
    private long wrong;
    private long commit;
    private long resolution;

    @BeforeEach
    void fixture() {
        String unique = UUID.randomUUID().toString();
        String serverUrl = "https://" + unique + ".example.com";
        serverId = Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, serverUrl))
                .getId());
        wrong = user(1, "wrong");
        repositoryId =
                Objects.requireNonNull(fixtureRows.queryForObject("""
            INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,visibility)
            VALUES (1,?,'repo',?,false,false,false,'https://example.com/repo','PUBLIC') RETURNING id
            """, Long.class, serverId, "repair/" + unique));
        commit = commit(EMAIL, wrong);
        resolution = Objects.requireNonNull(fixtureRows.queryForObject("""
            INSERT INTO git.account_question(repository_id,commit_id,actor_id,state,attempts)
            SELECT ?,commit_id,actor_id,'PENDING',0 FROM git.commit_actor WHERE commit_id=? AND role='AUTHOR' RETURNING id
            """, Long.class, repositoryId, commit));
    }

    @Test
    void shouldClearTheOldActorWhenTheProviderSaysNoAccount() {
        apply(new Answer.NoAccount());

        assertThat(new GitActorRows(fixtureRows).account(commit, "AUTHOR")).isNull();
    }

    /** An erasure holds its person before it locks a commit. A correction that holds the commit must not wait for it. */
    @Test
    void shouldNotWaitForThePersonWhoKeepsTheCommitWhenTheProviderNamesAnErasedOne() throws Exception {
        fixtureRows.update("UPDATE provider_user SET email=? WHERE id=?", EMAIL, wrong);
        var erasing = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> removals.holdForErasure(List.of(new PersonIdentity(serverId, "1", null))),
                () -> erasure.lockForMarks(List.of(commit)));
        var applied = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> apply(new Answer.Erased())));

        erasing.commitAfter(
                applied, () -> assertThat(erasing.blockedStatements()).isEmpty());

        assertThat(applied.get(30, TimeUnit.SECONDS).outcome()).isEqualTo("erased");
        assertThat(new GitActorRows(fixtureRows).account(commit, "AUTHOR")).isEqualTo(wrong);
    }

    private CommitIdentityResolutionService.Result apply(Answer answer) {
        return service.apply(resolution, repositoryId, serverId, EMAIL, answer);
    }

    private long user(long nativeId, String login) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                serverId,
                login));
    }

    private long commit(String email, long actor) {
        long id = Objects.requireNonNull(fixtureRows.queryForObject(
                """
            INSERT INTO git.commit(sha,message,authored_at,committed_at,created_at,updated_at,
                additions,deletions,changed_files,repository_id)
            VALUES (?,'Work',?,?,?,?,0,0,0,?) RETURNING id
            """,
                Long.class,
                UUID.randomUUID().toString().replace("-", "") + "00000000",
                Timestamp.from(AT),
                Timestamp.from(AT),
                Timestamp.from(AT),
                Timestamp.from(AT),
                repositoryId));
        new GitActorRows(fixtureRows).add(id, "AUTHOR", actor, "", email);
        return id;
    }
}
