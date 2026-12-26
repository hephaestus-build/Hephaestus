package de.tum.cit.aet.hephaestus.reviews.adapter;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ResultAccountAbsorptionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"ACTIVE", "BLOCKED"})
    void shouldHoldBothAccountsWhenReviewsStartsToMoveResults(Account.Status targetStatus) throws Exception {
        var link = link(Account.Status.UNCLAIMED, targetStatus);
        var claim = verifiedClaim(link.target(), link.source(), link.identity());
        var claiming = new AtomicInteger();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var move = Objects.requireNonNull(transactions.execute(status -> {
                // Hold just the review. The first statement of the Reviews contributor must wait here.
                int holder = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT pg_backend_pid() FROM review WHERE id=? AND workspace_id=? FOR UPDATE",
                        Integer.class,
                        link.review(),
                        link.workspace()));
                var pending = executor.submit(() -> transactions.executeWithoutResult(tx -> {
                    claiming.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    people.absorbUnclaimed(claim);
                }));
                await().pollInSameThread()
                        .atMost(Duration.ofSeconds(15))
                        .until(() -> claiming.get() != 0
                                && Boolean.TRUE.equals(jdbc.queryForObject(
                                        "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, holder, claiming.get())));
                assertThat(owner(link)).isEqualTo(link.source());
                assertThat(jdbc.queryForList(
                                "SELECT id FROM account WHERE id IN (?, ?) FOR NO KEY UPDATE SKIP LOCKED",
                                Long.class,
                                link.source(),
                                link.target()))
                        .isEmpty();
                return pending;
            }));
            move.get(30, TimeUnit.SECONDS);
        }
        assertThat(owner(link)).isEqualTo(link.target());
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE,ACTIVE",
        "BLOCKED,ACTIVE",
        "DELETING,ACTIVE",
        "DELETED,ACTIVE",
        "UNCLAIMED,UNCLAIMED",
        "UNCLAIMED,DELETING",
        "UNCLAIMED,DELETED"
    })
    void shouldRefuseOtherAccountStatesBeforeTheResultMoves(Account.Status source, Account.Status target) {
        var link = link(source, target);
        var claim = verifiedClaim(link.target(), link.source(), link.identity());
        assertThatThrownBy(() -> people.absorbUnclaimed(claim))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Only an unclaimed account can be absorbed by its verified owner.");
        assertThat(owner(link)).isEqualTo(link.source());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheNewerOfTwoCurrentResultsOfOneReview(boolean movedIsNewer) {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        var kept = beside(link, movedIsNewer ? -1 : 1, null);

        join(link);

        assertThat(state(link, movedIsNewer ? link.result() : kept)).isEqualTo(new State(link.target(), null, null));
        var loser = state(link, movedIsNewer ? kept : link.result());
        assertThat(loser.owner()).isEqualTo(link.target());
        assertThat(loser.reason()).isEqualTo("OUTRANKED");
        assertThat(loser.endedAt()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldOutrankTheOlderOfTwoEndedResultsOfOneReviewAndKeepItsEnd(boolean movedIsNewer) {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        end(link, link.result(), "WORK_CHANGED");
        var other = beside(link, movedIsNewer ? -1 : 1, "REPLACED");
        var winner = movedIsNewer ? link.result() : other;
        var loser = movedIsNewer ? other : link.result();
        var winnerBefore = state(link, winner);
        var loserBefore = state(link, loser);

        join(link);

        assertThat(state(link, winner))
                .isEqualTo(new State(link.target(), winnerBefore.reason(), winnerBefore.endedAt()));
        assertThat(state(link, loser)).isEqualTo(new State(link.target(), "OUTRANKED", loserBefore.endedAt()));
    }

    @Test
    void shouldKeepBothEndsWhenOneResultOfTheReviewWasAlreadyOutranked() {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        end(link, link.result(), "WORK_CHANGED");
        var outranked = beside(link, 1, "OUTRANKED");
        var before = state(link, link.result());
        var outrankedBefore = state(link, outranked);

        join(link);

        assertThat(state(link, link.result())).isEqualTo(new State(link.target(), before.reason(), before.endedAt()));
        assertThat(state(link, outranked)).isEqualTo(outrankedBefore);
    }

    @Test
    void shouldKeepTheCurrentResultWhenANewerOneOfTheReviewHasEnded() {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        var ended = beside(link, 1, "REPAIRED");
        var endedBefore = state(link, ended);

        join(link);

        assertThat(state(link, link.result())).isEqualTo(new State(link.target(), null, null));
        assertThat(state(link, ended)).isEqualTo(new State(link.target(), "OUTRANKED", endedBefore.endedAt()));
    }

    @Test
    void shouldChangeNoResultOfAnotherWorkspaceWhenAccountsAreJoined() {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        end(link, link.result(), "WORK_CHANGED");
        beside(link, -1, "WORK_CHANGED");
        // The same practice and source id, with a pair of two other people.
        var elsewhere = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        end(elsewhere, elsewhere.result(), "WORK_CHANGED");
        var besideElsewhere = beside(elsewhere, -1, "REPLACED");
        var before = state(elsewhere, elsewhere.result());
        var besideBefore = state(elsewhere, besideElsewhere);

        join(link);

        assertThat(state(elsewhere, elsewhere.result())).isEqualTo(before);
        assertThat(state(elsewhere, besideElsewhere)).isEqualTo(besideBefore);
    }

    private record State(
            long owner, @Nullable String reason, @Nullable Instant endedAt) {}

    private State state(Link link, UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT person_account_id, end_reason, ended_at FROM result WHERE id=? AND workspace_id=?",
                (rows, index) -> {
                    var endedAt = rows.getTimestamp(3);
                    return new State(rows.getLong(1), rows.getString(2), endedAt == null ? null : endedAt.toInstant());
                },
                result,
                link.workspace()));
    }

    private void join(Link link) {
        var claim = verifiedClaim(link.target(), link.source(), link.identity());
        transactions.executeWithoutResult(status -> people.absorbUnclaimed(claim));
    }

    private void end(Link link, UUID result, String reason) {
        jdbc.update(
                "UPDATE result SET ended_at=recorded_at + interval '1 second', end_reason=? WHERE id=? AND workspace_id=?",
                reason,
                result,
                link.workspace());
    }

    /** A result of the target account for the same review, practice and item, recorded so many minutes later. */
    private UUID beside(Link link, int minutes, @Nullable String reason) {
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER') ON CONFLICT DO NOTHING",
                link.workspace(),
                link.target());
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,
                    person_account_id,outcome,summary,evidence,coverage,recorded_at)
                SELECT ?,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,
                    ?,outcome,summary,evidence,coverage,recorded_at + make_interval(mins => ?)
                FROM result WHERE id=? AND workspace_id=?
                """, id, link.target(), minutes, link.result(), link.workspace());
        if (reason != null) end(link, id, reason);
        return id;
    }

    private record Link(long workspace, UUID review, UUID result, long source, long target, PersonIdentity identity) {}

    private Link link(Account.Status sourceStatus, Account.Status targetStatus) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
        var identity = new PersonIdentity(
                Objects.requireNonNull(provider.getId()), UUID.randomUUID().toString(), null);
        long source = people.ensureHuman(identity, "Roster member").requireAccountId();
        long target = Objects.requireNonNull(accounts.saveAndFlush(AccountFixtures.withStatus("Owner", targetStatus))
                .getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("link-" + UUID.randomUUID()));
        var work = fixtures.work(workspace, "check-links", "chat.thread", 1L);
        var result = fixtures.result(work, source, "Before the accounts were joined");
        var roster = accounts.findById(source).orElseThrow();
        AccountFixtures.moveTo(roster, sourceStatus);
        accounts.saveAndFlush(roster);
        return new Link(workspace.getId(), work.review().getId(), result.getId(), source, target, identity);
    }

    private long owner(Link link) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT person_account_id FROM result WHERE id=? AND workspace_id=?",
                Long.class,
                link.result(),
                link.workspace()));
    }
}
