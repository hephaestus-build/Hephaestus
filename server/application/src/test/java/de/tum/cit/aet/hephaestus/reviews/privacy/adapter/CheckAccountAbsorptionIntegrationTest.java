package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class CheckAccountAbsorptionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private VerifiedAccountAbsorption absorption;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"ACTIVE", "BLOCKED"})
    void shouldHoldBothAccountsWhenReviewsStartsToMoveChecks(Account.Status targetStatus) throws Exception {
        var link = link(Account.Status.UNCLAIMED, targetStatus);
        var claim = verifiedClaim(link.target(), link.source(), link.identity());
        var claiming = new AtomicInteger();
        var organization = OrganizationContext.current().orElseThrow();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var move = Objects.requireNonNull(fixtureSql
                    .transactionsOf(link.workspace())
                    .execute(status -> {
                        // Hold just the review. The first statement of the Reviews contributor must wait here.
                        int holder = Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT pg_backend_pid() FROM review WHERE id=? AND workspace_id=? FOR UPDATE",
                                Integer.class,
                                link.review(),
                                link.workspace()));
                        var pending = executor.submit(() -> organization
                                .bind()
                                .run(() -> transactions.executeWithoutResult(tx -> {
                                    claiming.set(Objects.requireNonNull(
                                            jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                                    absorption.absorbUnclaimed(claim);
                                })));
                        await().pollInSameThread()
                                .atMost(Duration.ofSeconds(15))
                                .until(() -> claiming.get() != 0
                                        && Boolean.TRUE.equals(jdbc.queryForObject(
                                                "SELECT ? = ANY(pg_blocking_pids(?))",
                                                Boolean.class,
                                                holder,
                                                claiming.get())));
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

    @Test
    void shouldMoveTheChecksOfEveryWorkspace() {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second-" + UUID.randomUUID()));
        var check = fixtures.check(
                fixtures.work(second, "second-check", "slack.thread", 2L), link.source(), "In another workspace");

        absorption.absorbUnclaimed(verifiedClaim(link.target(), link.source(), link.identity()));

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT about_account_id FROM review_check WHERE id IN (?,?)",
                                Long.class,
                                link.check(),
                                check.getId()))
                .containsExactly(link.target(), link.target());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAcceptedTargetsAndCloseOnlyThePendingDuplicateOnAbsorption(boolean pending) {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var run = UUID.randomUUID();
        owner.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                    queued_at,last_position) VALUES (?,?,?,'{}','[]',now(),0)
                """, link.workspace(), link.review(), run);
        var accepted = UUID.randomUUID();
        var original = UUID.randomUUID();
        for (var id : new UUID[] {accepted, original}) {
            boolean open = pending && id.equals(original);
            long account = id.equals(accepted) ? link.target() : link.source();
            owner.update("""
                    INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,
                        item_id,person_account_id,role,closed_at,closure_digest)
                    SELECT ?,c.workspace_id,c.review_id,?,p.practice_version_id,p.practice_id,c.item_id,?,'AUTHOR',
                        CASE WHEN ? THEN NULL ELSE now() END,?
                    FROM review_check c JOIN review_practice p ON p.workspace_id=c.workspace_id AND p.review_id=c.review_id WHERE c.workspace_id=? AND c.id=?
                    """, id, run, account, open, open ? null : id.toString(), link.workspace(), link.check());
        }
        absorption.absorbUnclaimed(verifiedClaim(link.target(), link.source(), link.identity()));
        assertThat(owner.queryForList("""
                SELECT person_account_id FROM review_target WHERE workspace_id=? AND run_id=?
                """, Long.class, link.workspace(), run))
                .containsExactly(link.target(), link.target());
        assertThat(owner.queryForObject("""
                SELECT closure_digest FROM review_target WHERE workspace_id=? AND id=? AND closed_at IS NOT NULL
                """, String.class, link.workspace(), accepted))
                .isEqualTo(accepted.toString());
        assertThat(owner.queryForObject("""
                SELECT coalesce(reason,closure_digest) FROM review_target
                WHERE workspace_id=? AND id=? AND closed_at IS NOT NULL
                """, String.class, link.workspace(), original))
                .isEqualTo(pending ? "ACCOUNT_ABSORBED" : original.toString());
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
    void shouldRefuseOtherAccountStatesBeforeTheCheckMoves(Account.Status source, Account.Status target) {
        var link = link(source, target);
        var claim = verifiedClaim(link.target(), link.source(), link.identity());
        assertThatThrownBy(() -> absorption.absorbUnclaimed(claim))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Only an unclaimed account can be absorbed by its verified owner.");
        assertThat(owner(link)).isEqualTo(link.source());
    }

    @Test
    void shouldDiscardRatherThanTransferPrivateCasesAtAbsorption(
            @Autowired CheckAccountAbsorptionContributor contributor) {
        var link = link(Account.Status.UNCLAIMED, Account.Status.ACTIVE);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        // An unclaimed account cannot sign in. Plant an old row to check the foreign key before deletion.
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long item = WorkFixtures.supply(
                        link.workspace(), WorkFixtures.active(link.workspace(), selectedKind), selectedKind, "1", null)
                .itemId();
        for (long account : new long[] {link.source(), link.target()})
            owner.update("""
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies)
                VALUES(gen_random_uuid(),?,?,?,'1',now(),
                '{"kind":"github.pull_request","identities":[],"repositories":[],"roles":[],"writers":[],"discussion":[],"sourceRepositories":[],"limitations":[]}')
                """, link.workspace(), account, item);
        var trial = UUID.randomUUID();
        owner.update("""
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,status,
                               ordered_at,version_kind,audience,saved_case_id)
            SELECT ?,workspace_id,item_id,'github.pull_request','TRIAL','1','TRIAL',account_id,'RUNNING',now(),
                   'ITEM_REVISION','OPERATIONAL',id
            FROM evaluation_case WHERE workspace_id=? AND account_id=?
            """, trial, link.workspace(), link.source());
        assertThatThrownBy(() ->
                        transactions.executeWithoutResult(status -> contributor.finish(link.target(), link.source())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The unclaimed account still owns saved cases.");
        absorption.absorbUnclaimed(verifiedClaim(link.target(), link.source(), link.identity()));
        assertThat(owner.queryForMap(
                        "SELECT saved_case_id FROM review WHERE workspace_id=? AND id=?", link.workspace(), trial))
                .containsEntry("saved_case_id", null);
        assertThat(owner.queryForList(
                        "SELECT account_id FROM evaluation_case WHERE workspace_id=?", Long.class, link.workspace()))
                .containsExactly(link.target());
    }

    private record Link(long workspace, UUID review, UUID check, long source, long target, PersonIdentity identity) {}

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
        var work = fixtures.work(workspace, "check-links", "slack.thread", 1L);
        var check = fixtures.check(work, source, "Before the accounts were joined");
        var roster = accounts.findById(source).orElseThrow();
        AccountFixtures.moveTo(roster, sourceStatus);
        accounts.saveAndFlush(roster);
        return new Link(workspace.getId(), work.review().getId(), check.getId(), source, target, identity);
    }

    private long owner(Link link) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT about_account_id FROM review_check WHERE id=? AND workspace_id=?",
                Long.class,
                link.check(),
                link.workspace()));
    }
}
