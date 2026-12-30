package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.AccountDeletionAdmission;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.aimodels.proxy.DraftCallFixture;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls.Admission;
import de.tum.cit.aet.hephaestus.aimodels.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * What it needs to send a report, to change a sharing choice, to resolve or reopen a report and to change the
 * destinations, and how these and the admission of a draft take turns with an erasure and a workspace purge.
 */
class ReportAdmissionIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final String SEND_HOLDS_THE_QUOTA = "product-feedback-submit";
    private static final String CHOICE_READ_THE_SETTINGS = "from product_feedback_destination";
    private static final String CHOICE_READ_THE_WORKSPACES = "SELECT DISTINCT workspace_id FROM product_feedback";
    private static final String HOLDS_THE_ACCOUNT = "SELECT status = 'ACTIVE' OR";
    private static final String ADMIN_IS_HELD = "SELECT status FROM account WHERE id =";
    private static final String ERASURE_DELETED_THE_REPORTS = "DELETE FROM identity WHERE account_id";
    private static final String REMOVAL_HOLDS_THE_FILINGS = "FROM product_feedback_filing f JOIN product_feedback p";
    private static final String HOLDS_THE_FILING = "for no key update";
    private static final String PURGE_DELETED_THE_REPORT = "DELETE FROM product_feedback WHERE";
    private static final Map<String, Object> NOTHING = Map.of("reports", 0L, "filings", 0L, "choices", 0L);
    private static final Map<String, Object> ONLY_THE_CHOICE = Map.of("reports", 0L, "filings", 0L, "choices", 1L);

    @Autowired
    private FeedbackService feedback;

    @Autowired
    private MyReportsService reports;

    @Autowired
    private DestinationService destinationSettings;

    @Autowired
    private ReportDeletion accountStep;

    @Autowired
    private FeedbackWorkspacePurgeAdapter workspaceStep;

    @Autowired
    private ProductFeedbackDraftCalls drafts;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ProductFeedbackDestinationRepository destinations;

    @Autowired
    private AccountDeletionAdmission deletions;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private JdbcTemplate jdbc;

    private ProductFeedbackDestination previous;
    private long author;

    @BeforeEach
    void setUp() {
        previous = destination();
        var destination = destination();
        destination.setPublicRepository("acme/feedback");
        destinations.save(destination);
        author = account();
    }

    @AfterEach
    void tearDown() {
        accountStep.eraseAccount(author);
        destinations.save(previous);
    }

    @Test
    void shouldTakeTurnsWithTheErasureOfTheAuthorWhenAReportIsSent() {
        var met = meetings.meet(Tx.stopping(sending(null), SEND_HOLDS_THE_QUOTA), Tx.running(this::eraseAuthor));

        assertErased();
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void shouldNeedAnActiveAccountToSendAReport() {
        var met = meetings.meet(Tx.stopping(this::eraseAuthor, ERASURE_DELETED_THE_REPORTS), Tx.running(sending(null)));

        assertErased();
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** The admission of an erasure selects its rows. Another admin can take one of them before the steps run. */
    @Test
    void shouldClearOnlyTheErasedAdminFromTheReportsThatAreResolved() {
        long erased = account();
        long other = account();
        UUID taken = resolvedBy(erased);
        UUID kept = resolvedBy(erased);

        admitErasure(erased);
        feedback.triage(taken, true, other);
        personData.eraseForAccount(erased);

        assertThat(accounts.findById(erased).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(resolver(taken)).isEqualTo(other);
        assertThat(resolver(kept)).isNull();
    }

    @Test
    void shouldClearOnlyTheErasedAdminFromTheDestinations() {
        long first = account();
        long second = account();

        changeDestinations(first);
        admitErasure(first);
        changeDestinations(second);
        personData.eraseForAccount(first);

        assertThat(accounts.findById(first).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(destination().getUpdatedByAccountId()).isEqualTo(second);

        personData.eraseForAccount(second);

        assertThat(destination().getUpdatedByAccountId()).isNull();
    }

    @Test
    void shouldTakeTurnsWithThePurgeOfTheWorkspaceWhenAReportIsSent() {
        Workspace workspace = workspaceOfAuthor();

        var met = meetings.meet(Tx.stopping(sending(workspace), HOLDS_THE_ACCOUNT), Tx.running(() -> purge(workspace)));

        assertThat(left()).containsEntry("reports", 0L);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void shouldNeedAnActiveWorkspaceToSendAReportFromIt() {
        Workspace workspace = workspaceOfAuthor();

        var met = meetings.meet(
                Tx.stopping(() -> purge(workspace), REMOVAL_HOLDS_THE_FILINGS), Tx.running(sending(workspace)));

        assertThat(left()).containsEntry("reports", 0L);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldTakeTurnsWithTheErasureWhenTheChoiceChanges() {
        var met = meetings.meet(Tx.stopping(this::choose, CHOICE_READ_THE_SETTINGS), Tx.running(this::eraseAuthor));

        assertErased();
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void shouldNeedAnActiveAccountToChangeTheChoice() {
        var met = meetings.meet(Tx.stopping(this::eraseAuthor, ERASURE_DELETED_THE_REPORTS), Tx.running(this::choose));

        assertErased();
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldTakeTurnsWithThePurgeOfAReportsWorkspaceWhenTheChoiceComesFirst() {
        Workspace workspace = workspaceOfAuthor();
        send(workspace);

        var met = meetings.meet(Tx.stopping(this::choose, HOLDS_THE_ACCOUNT), Tx.running(() -> purge(workspace)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
        assertThat(left()).isEqualTo(ONLY_THE_CHOICE);
    }

    @Test
    void shouldTakeTurnsWithThePurgeOfAReportsWorkspaceWhenThePurgeComesFirst() {
        Workspace workspace = workspaceOfAuthor();
        send(workspace);

        var met =
                meetings.meet(Tx.stopping(() -> purge(workspace), REMOVAL_HOLDS_THE_FILINGS), Tx.running(this::choose));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.OK);
        assertThat(left()).isEqualTo(ONLY_THE_CHOICE);
    }

    /** The choice read that the person has no reports. Then they send one, and its workspace is purged. */
    @Test
    void shouldHoldTheWorkspaceOfAReportThatComesWhileTheChoiceChanges() {
        Workspace workspace = workspaceOfAuthor();
        Supplier<Boolean> sentAndPurged = () -> {
            send(workspace);
            return purge(workspace);
        };

        var met = meetings.meet(
                Tx.stopping(this::choose, CHOICE_READ_THE_WORKSPACES),
                Tx.stopping(sentAndPurged, REMOVAL_HOLDS_THE_FILINGS));

        assertThat(met.first()).isEqualTo(HttpStatus.OK);
        assertThat(left()).isEqualTo(ONLY_THE_CHOICE);
    }

    @Test
    void shouldTakeTurnsWithTheAccountStepOfTheErasureWhenAReportMayBecomePublic() {
        UUID report = privateReport();

        var met = meetings.meet(Tx.stopping(allowingPublic(report), HOLDS_THE_FILING), Tx.running(this::accountStep));

        assertThat(left()).isEqualTo(NOTHING);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void shouldNeedAReportToLetItBecomePublic() {
        UUID report = privateReport();

        var met = meetings.meet(
                Tx.stopping(this::accountStep, REMOVAL_HOLDS_THE_FILINGS), Tx.running(allowingPublic(report)));

        assertThat(left()).isEqualTo(NOTHING);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.CONFLICT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeedAnActiveAccountToTriageAReport(boolean resolved) {
        UUID report = savedForAdmins(null);
        long admin = account();
        jdbc.update("UPDATE product_feedback SET resolved_at = now() WHERE id = ? AND NOT ?", report, resolved);
        var before = triaged(report);

        var met = meetings.meet(
                Tx.stopping(() -> erase(admin), ERASURE_DELETED_THE_REPORTS),
                Tx.running(triaging(report, resolved, admin)));

        assertThat(triaged(report)).isEqualTo(before);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldNeedAnActiveAccountToChangeTheDestinations() {
        long admin = account();
        var before = destinationRow();

        var met = meetings.meet(
                Tx.stopping(() -> erase(admin), ERASURE_DELETED_THE_REPORTS),
                Tx.running(() -> answer(() -> destinationSettings.update(
                        new FilingDTOs.UpdateProductFeedbackDestinationsDTO(null, null, null, 7, false, false, false),
                        admin))));

        assertThat(destinationRow()).isEqualTo(before);
        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldTakeTurnsWithThePurgeOfAReportsWorkspaceWhenTheTriageComesFirst() {
        Workspace workspace = workspaceOfAuthor();
        UUID report = savedForAdmins(workspace);

        var met = meetings.meet(
                Tx.stopping(triaging(report, true, author), ADMIN_IS_HELD), Tx.running(() -> purge(workspace)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(HttpStatus.OK);
        assertThat(left()).isEqualTo(NOTHING);
    }

    @Test
    void shouldTakeTurnsWithThePurgeOfAReportsWorkspaceWhenATriageComesSecond() {
        Workspace workspace = workspaceOfAuthor();
        UUID report = savedForAdmins(workspace);

        var met = meetings.meet(
                Tx.stopping(() -> purge(workspace), REMOVAL_HOLDS_THE_FILINGS),
                Tx.running(triaging(report, true, author)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(left()).isEqualTo(NOTHING);
    }

    /**
     * The transaction of the purge step then takes the destinations, so the two stop each other if the waiting draft
     * holds them. It stands for a purge that waits for an admin whose change waits for the destinations.
     */
    @Test
    void shouldNotHoldTheDestinationsWhileADraftWaitsForAReportThatAPurgeHolds() {
        Workspace workspace = workspaceOfAuthor();
        UUID report = send(workspace, false);
        Supplier<Boolean> purgeThenDestinations = () -> transactions.execute(status -> {
            workspaceStep.deleteWorkspaceData(workspace.getId());
            return destinations
                    .findForUpdate(ProductFeedbackDestination.SINGLETON)
                    .isPresent();
        });

        var met = meetings.meet(
                Tx.stopping(purgeThenDestinations, REMOVAL_HOLDS_THE_FILINGS),
                Tx.running(() -> transactions.execute(status -> drafts.admitCall(report, 1, 1))));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isTrue();
        assertThat(met.second()).isEqualTo(Admission.INELIGIBLE);
    }

    /**
     * The purge settles the open call of a draft, so it holds the installation budget until its end. There it changes
     * the account of the admin, who is a member.
     */
    @Test
    void shouldTakeTurnsWithAPurgeAndAChangeOfTheDestinationsWhenADraftIsAdmitted() {
        long model = draftingModel();
        Workspace workspace = workspaceOfAuthor();
        UUID purged = draftCall(send(workspace, false), model).open();
        sentAMinuteAgo();
        var call = draftCall(send(null, false), model);

        var met = meetings.meet(
                Tx.stopping(() -> purge(workspace), PURGE_DELETED_THE_REPORT),
                Tx.running(call::open),
                Tx.running(() -> answer(() -> destinationSettings.update(
                        new FilingDTOs.UpdateProductFeedbackDestinationsDTO(null, null, model, 50, false, false, false),
                        author))));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.third()).isEqualTo(HttpStatus.OK);
        assertThat(callState(purged)).isEqualTo("SETTLED");
        assertThat(callState(met.second())).isEqualTo("OPEN");
    }

    @Test
    void shouldSettleTheCallThatOpenedJustBeforeAccountErasure() {
        long model = draftingModel();
        UUID report = send(null, false);
        var draft = draftCall(report, model);

        var met = meetings.meet(Tx.stopping(draft::open, HOLDS_THE_FILING), Tx.running(this::accountStep));

        assertThat(met.secondWaited()).isTrue();
        assertThat(left()).isEqualTo(NOTHING);
        assertSettled(report, met.first());
    }

    @Test
    void shouldSettleAnOpenDraftBeforeDeletingItsPersonalSpace() {
        long model = draftingModel();
        long space = PersonalSpaceFixtures.insert(jdbc, author);
        UUID report = send(workspaces.findById(space).orElseThrow(), false);
        UUID call = draftCall(report, model).open();
        var opened = usage(call);
        assertThat(opened).containsEntry("call_state", "OPEN").containsEntry("source_id", report);
        assertThat(opened.get("run_id")).isNotNull();

        transactions.executeWithoutResult(status -> lifecycle.erasePersonalSpace(author));

        assertThat(workspaces.existsById(space)).isFalse();
        assertSettled(report, call);
    }

    @Test
    void shouldRefuseTheCallThatWaitedForWorkspacePurge() {
        long model = draftingModel();
        Workspace workspace = workspaceOfAuthor();
        UUID report = send(workspace, false);
        var draft = draftCall(report, model);

        var met = meetings.meet(
                Tx.stopping(() -> purge(workspace), REMOVAL_HOLDS_THE_FILINGS), Tx.running(draft::openIfCurrent));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isEmpty();
        assertGone(report);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheMeasuredCostWithoutTheReportInEitherOrder(boolean deleteFirst) {
        long model = draftingModel();
        UUID report = send(null, false);
        var draft = draftCall(report, model);
        UUID call = draft.open();
        Supplier<Boolean> finish = () -> {
            draft.complete(call);
            return true;
        };

        var met = deleteFirst
                ? meetings.meet(Tx.stopping(this::accountStep, REMOVAL_HOLDS_THE_FILINGS), Tx.running(finish))
                : meetings.meet(Tx.stopping(finish, HOLDS_THE_FILING), Tx.running(this::accountStep));

        assertThat(met.secondWaited()).isTrue();
        assertGone(report);
        assertThat(usage(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("pricing_state", "PRICED")
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("run_id", null)
                .doesNotContainEntry("source_id", report);
        assertThat(jdbc.queryForObject(
                        "SELECT cost_usd FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?",
                        BigDecimal.class,
                        call))
                .isEqualByComparingTo("0.000036");
    }

    @Test
    void shouldRemoveEveryGenerationButKeepOtherWorkspacesAndOtherKindsOfCall() {
        long model = draftingModel();
        Workspace removed = workspaceOfAuthor();
        Workspace retained = workspaceOfAuthor();
        UUID report = send(removed, false);
        UUID call = draftCall(report, model).open();
        var bound = usage(call).get("cost_bound_usd");
        jdbc.update("""
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, deadline)
                VALUES (gen_random_uuid(), NULL, 'DRAFT_REPORT', 'BACKGROUND', ?, now() + interval '1 hour')
                """, new ProductFeedbackDrafts.Subject(report, 2).key());
        UUID settled = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt, model_kind,
                    funding_source, call_state, initial_pricing_state, pricing_state, cost_usd, occurred_at, started_at)
                VALUES (?, NULL, 'REPORT_DRAFT', 'PRODUCT_FEEDBACK_DRAFT', ?, 2, 'CHAT', 'INSTANCE', 'SETTLED',
                        'PRICED', 'PRICED', 0.15, now(), now())
                """, settled, report);
        var previous = usage(settled);
        UUID probe = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt, model_kind,
                    funding_source, settle_after, call_state, initial_pricing_state, pricing_state, cost_usd,
                    occurred_at, started_at)
                VALUES (?, NULL, 'PROBE', 'PROBE', ?, 0, 'CHAT', 'INSTANCE', now(), 'ENDED', 'PRICED', 'PRICED', 1, now(), now())
                """, probe, report);
        var originalProbe = usage(probe);
        sentAMinuteAgo();
        UUID other = send(retained, false);
        UUID otherCall = draftCall(other, model).open();
        var originalCall = usage(otherCall);

        purge(removed);

        assertSettled(report, call);
        assertThat(usage(call)).containsEntry("cost_bound_usd", bound);
        var detached = usage(settled);
        assertThat(detached).doesNotContainEntry("source_id", report);
        assertThat(detached.get("source_id")).isNotEqualTo(usage(call).get("source_id"));
        assertThat(detached)
                .containsEntry("call_state", "SETTLED")
                .containsEntry("cost_usd", previous.get("cost_usd"))
                .containsEntry("pricing_state", previous.get("pricing_state"))
                .containsEntry("measurement_verification", previous.get("measurement_verification"));
        assertThat(usage(probe)).isEqualTo(originalProbe);
        assertThat(usage(otherCall)).isEqualTo(originalCall);
        assertThat(jdbc.queryForList("SELECT id FROM product_feedback WHERE account_id = ?", UUID.class, author))
                .containsExactly(other);
    }

    @Test
    void shouldRollBackDraftCleanupWithTheReportAndThenRetry() {
        long model = draftingModel();
        UUID report = send(null, false);
        UUID call = draftCall(report, model).open();
        var before = usage(call);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    accountStep();
                    assertSettled(report, call);
                    throw new IllegalStateException("Fail after report deletion");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Fail after report deletion");

        assertThat(usage(call)).isEqualTo(before);
        assertThat(left()).containsEntry("reports", 1L).containsEntry("filings", 1L);
        assertThat(jdbc.queryForObject(
                        "SELECT id FROM agent_run WHERE workspace_id IS NULL AND id = ?",
                        UUID.class,
                        before.get("run_id")))
                .isEqualTo(before.get("run_id"));
        accountStep();
        assertSettled(report, call);
    }

    @Test
    void shouldMeasureADetachedCallWhileErasureSettlesAnotherDraftWithoutFilings() {
        long model = draftingModel();
        UUID first = send(null, false);
        var draft = draftCall(first, model);
        UUID call = draft.open();
        sentAMinuteAgo();
        UUID second = send(null, false);
        var scope = new PersonScope(author, List.of(), List.of());
        var ledger = beans.getBean(AgentPersonDataCatalog.class).contributors().stream()
                .filter(store -> store.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> ledger.erase(ledger.select(scope), scope));
        var detached = usage(call);
        assertThat(detached).containsEntry("call_state", "SETTLED").doesNotContainEntry("source_id", first);
        assertThat(detached.get("run_id")).isNotNull();

        UUID other = draftCall(second, model).open();
        var stores = beans.getBean(ProductfeedbackPersonDataCatalog.class).contributors();
        var filings = stores.stream()
                .filter(store -> store.store().equals("product_feedback_filing"))
                .findFirst()
                .orElseThrow();
        var reports = stores.stream()
                .filter(store -> store.store().equals("product_feedback"))
                .findFirst()
                .orElseThrow();
        var selection = reports.select(scope);
        transactions.executeWithoutResult(status -> filings.erase(filings.select(scope), scope));

        var met = meetings.meet(
                Tx.stopping(
                        () -> transactions.execute(status -> reports.erase(selection, scope)),
                        "UPDATE llm_usage_event SET source_id"),
                Tx.running(() -> {
                    draft.complete(call);
                    return callState(call);
                }));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(2L);
        assertThat(met.second()).isEqualTo("ENDED");
        assertThat(usage(call)).containsEntry("run_id", null).containsEntry("source_id", detached.get("source_id"));
        assertThat(jdbc.queryForObject(
                        "SELECT cost_usd FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?",
                        BigDecimal.class,
                        call))
                .isEqualByComparingTo("0.000036");
        assertSettled(second, other);
    }

    @Test
    void shouldEraseOnlyFrozenReportsAndCountEachOnceEvenAfterTheFilingStep() {
        long model = draftingModel();
        UUID report = send(null, false);
        UUID call = draftCall(report, model).open();
        var scope = new PersonScope(author, List.of(), List.of());
        var stores = beans.getBean(ProductfeedbackPersonDataCatalog.class).contributors();
        var frozen = stores.stream()
                .filter(store -> store.store().equals("product_feedback"))
                .findFirst()
                .orElseThrow();
        var selection = frozen.select(scope);
        var filings = stores.stream()
                .filter(store -> store.store().equals("product_feedback_filing"))
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> filings.erase(filings.select(scope), scope));
        sentAMinuteAgo();
        UUID later = send(null, false);
        UUID unrelated = draftCall(later, model).open();
        var untouched = usage(unrelated);

        var count = transactions.execute(status -> frozen.erase(selection, scope));
        assertThat(count).isEqualTo(1L);
        assertSettled(report, call);
        var replay = transactions.execute(status -> frozen.erase(selection, scope));
        assertThat(replay).isZero();
        assertThat(usage(unrelated)).isEqualTo(untouched);
        assertThat(left()).containsEntry("reports", 1L).containsEntry("filings", 1L);
    }

    @Test
    void shouldDeleteAnOldReportWhenItsUnclaimedAccountIsAbsorbed() {
        var providers = beans.getBean(IdentityProviderRepository.class);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
        var identity = new PersonIdentity(
                Objects.requireNonNull(provider.getId()), UUID.randomUUID().toString(), null);
        var people = beans.getBean(PeopleRegistryService.class);
        long source = people.ensureHuman(identity, "Roster member").requireAccountId();
        long model = draftingModel();
        UUID report = send(null, false);
        UUID call = draftCall(report, model).open();
        // An unclaimed account cannot submit a new report. Reproduce an existing row before the merge.
        jdbc.update("UPDATE product_feedback SET account_id = ? WHERE id = ?", source, report);

        people.absorbUnclaimed(verifiedClaim(author, source, identity));

        assertThat(accounts.existsById(source)).isFalse();
        assertSettled(report, call);
    }

    private Map<String, @Nullable Object> usage(UUID call) {
        return jdbc.queryForMap("SELECT * FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?", call);
    }

    private void assertSettled(UUID report, UUID call) {
        assertGone(report);
        assertThat(usage(call))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null)
                .containsEntry("unreported_calls", 1)
                .containsEntry("run_id", null)
                .doesNotContainEntry("source_id", report);
        assertThat(jdbc.queryForObject(
                        "SELECT cost_bound_usd FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?",
                        BigDecimal.class,
                        call))
                .isPositive();
    }

    private void assertGone(UUID report) {
        assertThat(jdbc.queryForList("SELECT id FROM product_feedback WHERE id = ?", UUID.class, report))
                .isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM agent_run WHERE workspace_id IS NULL AND kind = 'DRAFT_REPORT' AND split_part(concurrency_key, ':', 2) = ?",
                        UUID.class,
                        report.toString()))
                .isEmpty();
    }

    private @Nullable String callState(UUID call) {
        return jdbc.queryForObject(
                "SELECT call_state FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?", String.class, call);
    }

    /** The first model call of the report's draft. A sandbox already holds the run. */
    private DraftCallFixture draftCall(UUID report, long model) {
        var draft = new ProductFeedbackDrafts.Subject(report, 1);
        var claim = Objects.requireNonNull(transactions.execute(status -> runs.claimSubject(
                                AgentRunRef.INSTANCE_SCOPE, draft.key(), Set.of(AgentRunKind.DRAFT_REPORT))
                        .orElseThrow()))
                .fence();
        return new DraftCallFixture(beans, draft, claim, model);
    }

    /** A person can send one report a minute. */
    private void sentAMinuteAgo() {
        jdbc.update(
                "UPDATE product_feedback SET submission_minute = submission_minute - interval '1 minute'"
                        + " WHERE account_id = ?",
                author);
    }

    /** With a price, so an open call has a bound that the budget counts. */
    private long draftingModel() {
        BudgetFixtures.installation(jdbc, null);
        var connection = connections.save(LlmCatalogTestFixtures.connection("draft-" + UUID.randomUUID()));
        var model =
                models.save(LlmCatalogTestFixtures.model(connection, "draft-" + UUID.randomUUID(), "draft-upstream"));
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(new BigDecimal("2"));
        price.setPer1mOutputUsd(new BigDecimal("8"));
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        var destination = destination();
        destination.setLlmModelId(model.getId());
        destinations.save(destination);
        return Objects.requireNonNull(model.getId());
    }

    /** An admin can triage only a report that does not go to GitHub. */
    private UUID savedForAdmins(@Nullable Workspace workspace) {
        UUID report = send(workspace, false);
        assertThat(jdbc.update(
                        "UPDATE product_feedback_filing SET state = 'SAVED', route = 'ADMINS' WHERE feedback_id = ?",
                        report))
                .isOne();
        return report;
    }

    private Supplier<HttpStatus> triaging(UUID report, boolean resolved, long admin) {
        return () -> answer(() -> feedback.triage(report, resolved, admin));
    }

    private Map<String, @Nullable Object> triaged(UUID report) {
        return jdbc.queryForMap(
                "SELECT resolved_at, resolved_by_account_id FROM product_feedback WHERE id = ?", report);
    }

    private Map<String, @Nullable Object> destinationRow() {
        return jdbc.queryForMap("SELECT * FROM product_feedback_destination");
    }

    /** A report with the box ticked, so it also records a choice. */
    private Supplier<HttpStatus> sending(@Nullable Workspace workspace) {
        return () -> answer(() -> send(workspace, true));
    }

    private void send(Workspace workspace) {
        send(workspace, false);
    }

    private UUID send(@Nullable Workspace workspace, boolean share) {
        return feedback.add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "The list jumps", null, share),
                        author,
                        workspace == null ? null : workspace.getId(),
                        false)
                .id();
    }

    private UUID privateReport() {
        UUID report = send(null, false);
        assertThat(jdbc.update("UPDATE product_feedback_filing SET route = 'PRIVATE' WHERE feedback_id = ?", report))
                .isOne();
        return report;
    }

    private UUID resolvedBy(long admin) {
        sentAMinuteAgo();
        UUID report = savedForAdmins(null);
        feedback.triage(report, true, admin);
        assertThat(resolver(report)).isEqualTo(admin);
        return report;
    }

    private @Nullable Long resolver(UUID report) {
        return jdbc.queryForObject(
                "SELECT resolved_by_account_id FROM product_feedback WHERE id = ?", Long.class, report);
    }

    /** Only the admission. A deletion by the person also starts the steps when it commits. */
    private void admitErasure(long account) {
        transactions.executeWithoutResult(status -> personData.admitAccountErasure(account));
    }

    private void changeDestinations(long admin) {
        destinationSettings.update(
                new FilingDTOs.UpdateProductFeedbackDestinationsDTO(null, null, null, 50, false, false, false), admin);
        assertThat(destination().getUpdatedByAccountId()).isEqualTo(admin);
    }

    /** Without the mention, so it also changes the filings. */
    private HttpStatus choose() {
        return answer(() -> reports.updateSharing(author, new FilingDTOs.UpdateProductFeedbackSharingDTO(true, false)));
    }

    /** It records a choice, because the person made none before. */
    private Supplier<HttpStatus> allowingPublic(UUID report) {
        return () -> answer(() -> reports.allowPublic(author, report, true));
    }

    private static HttpStatus answer(Runnable request) {
        try {
            request.run();
            return HttpStatus.OK;
        } catch (AccessForbiddenException refused) {
            return HttpStatus.FORBIDDEN;
        } catch (EntityNotFoundException refused) {
            return HttpStatus.NOT_FOUND;
        } catch (ResponseStatusException refused) {
            return HttpStatus.valueOf(refused.getStatusCode().value());
        }
    }

    private Boolean purge(Workspace workspace) {
        lifecycle.purgeWorkspace(workspace.getWorkspaceSlug());
        return true;
    }

    private Boolean accountStep() {
        accountStep.eraseAccount(author);
        return true;
    }

    private Boolean eraseAuthor() {
        return erase(author);
    }

    private Boolean erase(long account) {
        deletions.requestDeletion(account);
        personData.eraseForAccount(account);
        return true;
    }

    private void assertErased() {
        assertThat(left()).isEqualTo(NOTHING);
        assertThat(accounts.findById(author).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    private Map<String, @Nullable Object> left() {
        return jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM product_feedback WHERE account_id = a.id) AS reports,
                       (SELECT count(*) FROM product_feedback_filing f JOIN product_feedback p ON p.id = f.feedback_id
                         WHERE p.account_id = a.id) AS filings,
                       (SELECT count(*) FROM product_feedback_consent WHERE account_id = a.id) AS choices
                  FROM account a WHERE a.id = ?
                """, author);
    }

    private long account() {
        return Objects.requireNonNull(
                accounts.save(new Account("Author " + UUID.randomUUID())).getId());
    }

    private Workspace workspaceOfAuthor() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("sent-from-" + UUID.randomUUID()));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO membership (workspace_id, account_id, role, role_source)"
                                + " VALUES (?, ?, 'MEMBER', 'PERSON')",
                        workspace.getId(),
                        author);
        return workspace;
    }

    private ProductFeedbackDestination destination() {
        return destinations.findById(ProductFeedbackDestination.SINGLETON).orElseGet(ProductFeedbackDestination::new);
    }
}
