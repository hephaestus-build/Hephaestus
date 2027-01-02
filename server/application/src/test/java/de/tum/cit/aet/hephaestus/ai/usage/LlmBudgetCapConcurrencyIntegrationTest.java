package de.tum.cit.aet.hephaestus.ai.usage;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageService;
import de.tum.cit.aet.hephaestus.ai.budgets.UpdateLlmBudgetRequestDTO;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The two writers lock the workspace before they edit its separate budgets, in the same order as a purge. */
@Tag("integration")
class LlmBudgetCapConcurrencyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** Comfortably above the 5s lock timeout the locking reads declare, so a hang fails as a hang. */
    private static final int JOIN_TIMEOUT_SECONDS = 30;

    private static final long POLL_INTERVAL_MILLIS = 10;

    @Autowired
    private LlmUsageAdminService adminService;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void shouldRemoveOnlyThePurgedBudgetsAndRefuseAnEditThatWaitedForThePurge(boolean suspended, boolean ownProvider)
            throws Exception {
        var owner = persistUser("budget-purge-owner");
        var removed = createWorkspace("budget-remove", "Remove", "budget-remove", AccountType.ORG, owner);
        var other = createWorkspace("budget-keep", "Keep", "budget-keep", AccountType.ORG, owner);
        if (suspended) lifecycle.suspendWorkspace(removed.getWorkspaceSlug());
        Consumer<Workspace> edit = ownProvider
                ? ws -> llmUsageService.updateOwnProviderBudget(ws.getId(), OWN_PROVIDER_CAP)
                : ws -> adminService.updateBudget(
                        ws.getWorkspaceSlug(), new UpdateLlmBudgetRequestDTO(INSTANCE_CAP, null));
        race(
                OrganizationJobs.workspace(removed.getId())::run,
                removed,
                ws -> purgeIdle(lifecycle, ws.getWorkspaceSlug()),
                ws -> assertThatThrownBy(() -> edit.accept(ws)).isInstanceOf(EntityNotFoundException.class));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT workspace_id FROM llm_budget WHERE workspace_id IN (?, ?)",
                                Long.class,
                                removed.getId(),
                                other.getId()))
                .containsExactly(other.getId(), other.getId());
    }

    @Autowired
    private LlmUsageService llmUsageService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    private static final BigDecimal INSTANCE_CAP = new BigDecimal("250.00");
    private static final BigDecimal OWN_PROVIDER_CAP = new BigDecimal("40.00");

    static Stream<Arguments> writeOrder() {
        return Stream.of(
                Arguments.of("the instance admin gets there first"),
                Arguments.of("the workspace admin gets there first"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writeOrder")
    @DisplayName("both edits take the workspace lock before writing their budgets")
    void shouldPreserveBothChoicesWhenAdminsEditAtOnce(String scenario) throws Exception {
        boolean instanceAdminHoldsTheRow = scenario.startsWith("the instance admin");
        ProviderUser owner = persistUser("cap-race-owner-" + (instanceAdminHoldsTheRow ? "instance" : "workspace"));
        Workspace workspace = createWorkspace(
                "cap-race-" + (instanceAdminHoldsTheRow ? "instance" : "workspace"),
                "Cap Race",
                "cap-race-org-" + (instanceAdminHoldsTheRow ? "instance" : "workspace"),
                AccountType.ORG,
                owner);
        Consumer<Workspace> setInstanceCap = ws ->
                adminService.updateBudget(ws.getWorkspaceSlug(), new UpdateLlmBudgetRequestDTO(INSTANCE_CAP, null));
        Consumer<Workspace> setOwnProviderCap =
                ws -> llmUsageService.updateOwnProviderBudget(ws.getId(), OWN_PROVIDER_CAP);

        race(
                workspace,
                instanceAdminHoldsTheRow ? setInstanceCap : setOwnProviderCap,
                instanceAdminHoldsTheRow ? setOwnProviderCap : setInstanceCap);

        Workspace reloaded = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbcTemplate, reloaded.getId(), "INSTANCE"))
                .isEqualByComparingTo(INSTANCE_CAP);
        assertThat(BudgetFixtures.limit(jdbcTemplate, reloaded.getId(), "WORKSPACE"))
                .isEqualByComparingTo(OWN_PROVIDER_CAP);
    }

    /**
     * Runs {@code holder} in a transaction that stays open until Postgres reports {@code follower}
     * blocked behind it, so the follower is genuinely contending for the row rather than arriving
     * after the fact.
     */
    private void race(Workspace workspace, Consumer<Workspace> holder, Consumer<Workspace> follower) throws Exception {
        race(Runnable::run, workspace, holder, follower);
    }

    /** A purge selects its workspace before the transaction, so {@code asCaller} wraps the transaction of the holder. */
    private void race(
            Consumer<Runnable> asCaller, Workspace workspace, Consumer<Workspace> holder, Consumer<Workspace> follower)
            throws Exception {
        CountDownLatch holderHasTheRow = new CountDownLatch(1);
        CountDownLatch followerDispatched = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holding = pool.submit(OrganizationJobs.capture(
                    () -> asCaller.accept(() -> transactionTemplate.executeWithoutResult(tx -> {
                        holder.accept(workspace);
                        holderHasTheRow.countDown();
                        await(followerDispatched);
                        awaitFollowerBlockedOnThisRow();
                    }))));
            Future<?> following = pool.submit(OrganizationJobs.capture(() -> {
                await(holderHasTheRow);
                followerDispatched.countDown();
                follower.accept(workspace);
            }));
            holding.get(JOIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            following.get(JOIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Runs on the holder's own connection, so {@code pg_backend_pid()} names the blocked backend and the
     * wait cannot be satisfied by a sibling test blocking elsewhere in the shared container.
     */
    private void awaitFollowerBlockedOnThisRow() {
        Integer holderPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(JOIN_TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            // pg_stat_activity snapshots on first read and holds for the whole (long-lived) transaction;
            // the clear lets a backend that connects after that first poll still be seen.
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE CAST(? AS integer) = ANY(pg_blocking_pids(pid))",
                    Integer.class,
                    holderPid);
            if (blocked != null && blocked > 0) {
                return;
            }
            sleep(POLL_INTERVAL_MILLIS);
        }
        throw new IllegalStateException("the follower never contended for the row");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(JOIN_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("handoff timed out")
                    .isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis); // NOPMD - poll interval of a bounded wait
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
