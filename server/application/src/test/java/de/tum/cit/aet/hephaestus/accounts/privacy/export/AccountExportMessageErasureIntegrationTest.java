package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A ready export goes when something that it shows is erased, withdrawn or replaced, in the transaction of that change.
 * An export that does not show it stays. What a Mentor said has its own tests: SessionCopiesErasureIntegrationTest,
 * ErasurePendingAccountExportIntegrationTest and PersonalSessionOperationsTest.
 */
class AccountExportMessageErasureIntegrationTest extends BaseIntegrationTest implements EmptyConversationHistory {

    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String ERASED = "Alex reviewed the API.";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountExportRepository repository;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountExportWriter writer;

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ProfileRemovalAdapter removals;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldExpireOnlyTheOwnersPublishedCopyWhenTheProfileIsErased() {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        long unrelated =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        prefersShortReplies(owner);
        long published = readyExport(owner);
        long sibling = readyExport(unrelated);
        long pending = seedExport(owner);
        assertThat(payload(published, owner)).contains("short replies");

        removals.eraseAccount(owner);

        var expired = read(published, owner);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(sibling, unrelated).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(read(pending, owner).getStatus()).isEqualTo(AccountExport.Status.PENDING);
    }

    @Test
    void shouldExpireAnExportPublishedWhileProfileErasureWaitsForTheSources() throws Exception {
        long owner = Objects.requireNonNull(data.scenario().account().getId());
        prefersShortReplies(owner);
        long pending = seedExport(owner);
        var publication = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            ownerScope.ofJob(owner);
            assertThat(writer.finish(pending, owner, () -> ERASED.getBytes(StandardCharsets.UTF_8), "FAILED"))
                    .isEqualTo(AccountExportWriter.Generation.READY);
        });
        var erasure = CompletableFuture.runAsync(OrganizationJobs.capture(() -> removals.eraseAccount(owner)));
        publication.commitAfter(erasure, () -> assertThat(erasure).isNotDone());
        erasure.get(30, TimeUnit.SECONDS);
        var expired = read(pending, owner);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
    }

    /** Neither member has feedback, so only what Hephaestus said there can end the export. */
    @Test
    void shouldExpireOnlyTheReadyExportsOfTheMembersOfADeletedWorkspace() {
        var deleted = data.scenario();
        long member = Objects.requireNonNull(deleted.account().getId());
        var kept = data.scenario();
        long other = Objects.requireNonNull(kept.account().getId());
        var sessions = new SessionStores(runtime, objectMapper);
        sessions.saidNothingOfASource(deleted.workspace().getId(), member);
        sessions.saidNothingOfASource(kept.workspace().getId(), other);
        long memberExport = readyExport(member);
        long otherExport = readyExport(other);
        assertThat(payload(memberExport, member)).contains(SessionStores.UNRELATED);

        purgeIdle(lifecycle, deleted.workspace().getWorkspaceSlug());

        var expired = read(memberExport, member);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(otherExport, other).getStatus()).isEqualTo(AccountExport.Status.READY);
        assertThat(payload(otherExport, other)).contains(SessionStores.UNRELATED);
    }

    @Test
    void shouldCommitSourceExpiryAndConcurrentPersonErasure() throws Exception {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        var check = data.check(scenario, CheckOutcome.NOT_MET, AT);
        data.commentAt(check, AT);
        var response = PracticeModelTestFixtures.response(fixtureRows, check, ERASED);
        var transactions = new TransactionTemplate(transactionManager);
        long first = Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('account_export_id_seq')", Long.class));
        long second =
                Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('account_export_id_seq')", Long.class));
        transactions.executeWithoutResult(ignored -> {
            ownerScope.ofJob(owner);
            jdbc.update(
                    ReadyExportFence.CTE
                            + "INSERT INTO account_export(id, account_id, status, expires_at, payload)"
                            + " SELECT id, ?, 'READY', now() + interval '1 day', '\\x01'"
                            + " FROM fence CROSS JOIN (VALUES (?::bigint), (?::bigint)) exports(id)",
                    owner,
                    owner,
                    first,
                    second);
        });
        // A heap scan visits the higher ID first.
        HeapOrder.store("account_export", List.of(second, first));

        var store = TestDataOwner.contributors(personDataCatalogs).stream()
                .filter(candidate -> candidate.store().equals("account_export"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(owner, List.of(), List.of());
        var selection = new PersonDataSelection(List.of(
                new PersonDataSelection.RowKey(Map.of("id", Long.toString(second))),
                new PersonDataSelection.RowKey(Map.of("id", Long.toString(first)))));
        var expiry = HeldTransaction.holdIn(transactions, jdbc, () -> {
            ownerScope.ofJob(owner);
            jdbc.update(
                    "DELETE FROM feedback_response WHERE workspace_id=? AND id=?", check.getWorkspaceId(), response);
            // Pause before the transaction releases its first lock.
            jdbc.queryForObject("SELECT id FROM account_export WHERE id = ? FOR UPDATE", Long.class, first);
        });
        var erasure =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(ignored -> {
                    ownerScope.ofJob(owner);
                    jdbc.execute("SET LOCAL enable_indexscan = off");
                    jdbc.execute("SET LOCAL enable_bitmapscan = off");
                    assertThat(store.erase(selection, scope)).isEqualTo(2);
                })));
        expiry.commitAfter(erasure);
        erasure.get(20, TimeUnit.SECONDS);
        transactions.executeWithoutResult(ignored -> {
            ownerScope.ofJob(owner);
            assertThat(jdbc.queryForList("SELECT id FROM account_export WHERE id IN (?, ?)", Long.class, first, second))
                    .isEmpty();
        });
    }

    @Test
    void shouldExpireOnlyTheRecipientsExportWhenAnErasureRemovesTheFinding() {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        var check = data.check(scenario, CheckOutcome.NOT_MET, AT);
        var finding = data.commentAt(check, AT);
        long sibling =
                Objects.requireNonNull(data.member(check.getWorkspaceId()).getId());
        long unrelated = readyExport(sibling);
        long published = readyExport(owner);
        assertThat(payload(published, owner)).contains(finding.toString());

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.keepWorkspaceJob(check.getWorkspaceId());
            assertThat(jdbc.update("""
                    UPDATE feedback_plan SET owes = true
                    WHERE workspace_id = ? AND finding_id = ?
                    """, check.getWorkspaceId(), finding)).isOne();
        });
        assertThat(read(published, owner).getStatus()).isEqualTo(AccountExport.Status.READY);

        // Erasure removes the check and its findings together. A NOT_MET check must keep at least one finding.
        assertThat(OrganizationJobs.workspace(check.getWorkspaceId())
                        .call(() -> fixtureRows.update(
                                "DELETE FROM review_check WHERE workspace_id=? AND id=?",
                                check.getWorkspaceId(),
                                check.getId())))
                .isOne();
        var expired = read(published, owner);
        assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
        assertThat(expired.getPayload()).isNull();
        assertThat(read(unrelated, sibling).getStatus()).isEqualTo(AccountExport.Status.READY);
    }

    /** A worker of a release without the fence reads its sources unordered against an erasure: it may not publish. */
    @Test
    void shouldRefuseAPublicationThatDoesNotHoldTheOwnersExportFence() {
        var scenario = data.scenario();
        long owner = Objects.requireNonNull(scenario.account().getId());
        long exportId = seedExport(owner);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    ownerScope.ofJob(owner);
                    jdbc.update(
                            "UPDATE account_export SET status = 'READY', payload = ?, completed_at = now(),"
                                    + " expires_at = now() + interval '2 days' WHERE id = ?",
                            "Words read before an erasure.".getBytes(StandardCharsets.UTF_8),
                            exportId);
                }))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("published only under its owner's export fence");
        assertThat(read(exportId, owner).getStatus()).isEqualTo(AccountExport.Status.PENDING);
    }

    private void prefersShortReplies(long accountId) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(accountId);
            jdbc.update(
                    "INSERT INTO feedback_preference(id,account_id,words) VALUES (?, ?, 'short replies')",
                    UUID.randomUUID(),
                    accountId);
        });
    }

    private long readyExport(long accountId) {
        long exportId = seedExport(accountId);
        worker.generate(exportId, accountId);
        assertThat(read(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    private long seedExport(long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return repository.save(new AccountExport(accountId)).getId();
        }));
    }

    private AccountExport read(long exportId, long accountId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            ownerScope.ofJob(accountId);
            return repository.findById(exportId).orElseThrow();
        }));
    }

    private String payload(long exportId, long accountId) {
        return new String(Objects.requireNonNull(read(exportId, accountId).getPayload()), StandardCharsets.UTF_8);
    }
}
