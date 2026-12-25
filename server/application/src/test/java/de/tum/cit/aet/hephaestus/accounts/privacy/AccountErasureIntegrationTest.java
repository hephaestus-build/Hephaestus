package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountDeletionRecord;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OpenConnectAttempts;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceReservation;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.node.ObjectNode;

class AccountErasureIntegrationTest extends AbstractAccountErasureIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private WorkspaceNamespaceReservation namespaceReservations;

    @Autowired
    private WorkspaceSlugService workspaceSlugs;

    @Autowired
    private ProviderEventStore providerEvents;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountService accountService;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ExportGenerationWorker exportWorker;

    @Autowired
    private AccountExportRepository accountExports;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private Removals removals;

    @Autowired
    private ResultMarkRepository resultMarks;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private UserRepository users;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private GitHubInstallationBinding installationBinding;

    @Autowired
    private OpenConnectAttempts connectAttempts;

    @Autowired
    private ConversationEntryRepository conversationEntryRepository;

    @Autowired
    private ConversationTurnService conversationTurns;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private LlmUsageRecorder usageRecorder;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldEraseDeliveriesOfEveryProviderThatArriveBetweenPreviewAdmissionAndExecution() {
        eraseArrivals(false);
    }

    @Test
    void shouldEraseDeliveriesOfEveryProviderThatArriveBeforeAFailedRequestIsResumed() {
        eraseArrivals(true);
    }

    /**
     * Each erasure step commits on its own. A withdrawal hides its feedback's text, also from a new account export, so
     * the step that deletes a withdrawal never commits before the one that deletes its feedback.
     */
    @Test
    void shouldEraseFeedbackDecisionsNoEarlierThanTheirFeedback() {
        var order = registry.stores().stream().map(PersonDataContributor::store).toList();
        assertThat(order.indexOf("feedback")).isNotNegative();
        assertThat(order.indexOf("feedback_decision")).isGreaterThan(order.indexOf("feedback"));
    }

    @Test
    void shouldKeepWithdrawnWordsOutOfFreshExportsBetweenCommittedErasureSteps() {
        eraseOnlyReviewsAnd();
        var admin = new Account("Erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long developer = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Feedback recipient")).getId());
        var provider = ownGitLab("withdrawal-erasure");
        users.saveAndFlush(TestUserFactory.createUser(42L, "erasure-subject", provider));
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("withdrawal-erasure")));
        var affected = modelFixtures.work(workspace, "affected", "scm.pull_request", 71L);
        var kept = modelFixtures.work(workspace, "kept", "scm.pull_request", 72L);
        String withdrawnWords = "Feedback withdrawn before erasure.";
        String keptWords = "Unrelated feedback for the same recipient.";
        var affectedResult = modelFixtures.result(affected, developer, "Affected result");
        modelFixtures.copied(affectedResult, new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "42", null));
        var withdrawn = modelFixtures.feedback(
                affectedResult, FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, withdrawnWords);
        modelFixtures.feedback(
                modelFixtures.result(kept, developer, "Unrelated result"),
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.DELIVERED,
                keptWords);
        jdbc.update(
                """
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                VALUES (?,?,?,'ERASED',CAST(? AS jsonb))
                """,
                UUID.randomUUID(),
                workspace.getId(),
                affected.job().getId(),
                mapper.writeValueAsString(Map.of(
                        "identities", List.of(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "42", null)),
                        "repositories", List.of())));
        assertThat(freshAccountExport(developer)).contains(withdrawnWords, keptWords);

        jdbc.update("""
                INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note)
                VALUES (?,?,?,'WITHDRAW',?,'Withdraw the affected feedback')
                """, UUID.randomUUID(), workspace.getId(), withdrawn.getId(), operator);
        var preview = personData.preview(
                operator, null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
        UUID requestId = preview.request().getId();
        var selection = mapper.readTree(preview.request().getCountsJson());
        assertThat(selection.path("feedback").asLong()).isOne();
        assertThat(selection.path("feedback_decision").asLong()).isOne();
        personData.requestErasure(requestId, operator, false, false);

        // The service asks for journal proof after each committed step. Stop just before the feedback step.
        var visited = erasure().registry().stores().stream()
                .map(PersonDataContributor::store)
                .toList();
        String previousStore = visited.get(visited.indexOf("feedback") - 1);
        var paused = pauseAfterStore(requestId, previousStore);
        assertThat(PersonDataReceiptCounts.of(mapper, paused.getCompletedJson()))
                .doesNotContainKey("feedback");
        assertThat(freshAccountExport(developer))
                .contains(keptWords, withdrawn.getId().toString())
                .doesNotContain(withdrawnWords);

        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(feedbackRepository.findByIdAndWorkspaceId(withdrawn.getId(), withdrawn.getWorkspaceId()))
                .isEmpty();
        assertThat(freshAccountExport(developer))
                .contains(keptWords)
                .doesNotContain(withdrawnWords, withdrawn.getId().toString());
    }

    /**
     * The erasure of a test visits only the stores that the test names. {@link EveryStoreErasureIntegrationTest} visits
     * every store of the product with a row in each.
     */
    private void eraseOnly(String... names) {
        stores = names;
        personData = erasure().build();
    }

    private String @Nullable [] stores;

    /** The erasure of this test, with the stores that {@link #eraseOnly} chose. */
    private TestErasure erasure() {
        var erasure = TestErasure.of(beans);
        return stores == null ? erasure : erasure.only(stores);
    }

    /** The person's login, their links and the workspaces installed on their provider account. */
    private void eraseOnlyTheAccountAndItsNamespaces() {
        eraseOnly("user", "identity", "installation_account", "account");
    }

    /** The stores of {@link TestErasure#reviewsAnd}. */
    private void eraseOnlyReviewsAnd(String... others) {
        eraseOnly(TestErasure.reviewsAnd(others));
    }

    /** The feedback of a person with its copies outside Hephaestus. */
    private void eraseOnlyFeedbackAndItsCopies() {
        eraseOnly(
                "user",
                "repository_collaborator",
                "feedback_copy",
                "feedback_copy_location",
                "feedback_basis",
                "feedback",
                "feedback_copied_identity",
                "agent_action");
    }

    /**
     * Erases what the preview selected, for a test in which no row of the person comes later. It does not wait for the
     * open writes of other tests: {@link ErasureWaitsForOpenWritesIntegrationTest} proves that wait.
     */
    private void eraseAsPreviewed(UUID requestId) {
        ErasureFixtures.pastTheOpenWrites(jdbc, requestId);
        ErasureFixtures.run(personData, requestId);
    }

    private PersonDataRequest pauseAfterStore(UUID requestId, String store) {
        var shipping = mock(PrivacyJournalShipping.class);
        when(shipping.erasurePending(requestId))
                .thenAnswer(ignored -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT jsonb_exists(completed_json::jsonb, ?) FROM person_data_request WHERE id=?",
                        Boolean.class,
                        store,
                        requestId)));
        ErasureFixtures.pastTheOpenWrites(jdbc, requestId);
        ErasureFixtures.run(erasure().shipping(shipping).build(), requestId);

        var paused = personData.get(requestId).request();
        assertThat(paused.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(PersonDataReceiptCounts.of(mapper, paused.getCompletedJson()))
                .containsKey(store);
        return paused;
    }

    /** Neither the loss of the role nor a block of the administrator revokes an approval that they gave. */
    @Test
    void shouldFinishAnApprovedErasureWhenTheAdministratorLosesTheRoleAndIsBlockedBetweenPasses() {
        eraseOnlyTheAccountAndItsNamespaces();
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person")).getId());
        var id = personData.preview(adminId, personId, List.of()).request().getId();
        personData.requestErasure(id, adminId, false, false);
        pauseAfterStore(id, erasure().first());

        assertThat(jdbc.update("UPDATE account SET app_role='USER',status='BLOCKED' WHERE id=?", adminId))
                .isOne();
        ErasureFixtures.run(personData, id);

        var completed = personData.get(id).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getAdministratorAccountId()).isEqualTo(adminId);
        assertThat(accounts.findById(personId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    @Test
    void shouldFinishErasingProviderIdentitiesWhenTheAdministratorIsErasedBetweenPasses() {
        eraseOnly(
                "user",
                "identity",
                "person_data_request_administration",
                "person_data_store_administration",
                "account");
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var provider = ownGitLab("erasure");
        users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null);
        var id = personData.preview(adminId, null, List.of(identity)).request().getId();
        personData.requestErasure(id, adminId, false, false);
        var paused = pauseAfterStore(id, erasure().first());
        assertThat(personData.scope(paused).accountId()).isNull();

        ErasureFixtures.eraseAccount(personData, adminId);
        assertThat(personData.get(id).request().getAdministratorAccountId()).isNull();
        ErasureFixtures.run(personData, id);

        var completed = personData.get(id).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataStoreReceipt.read(mapper, completed.getCompletedJson())
                        .values())
                .allSatisfy(
                        receipt -> assertThat(receipt.administratorAccountId()).isNull());
    }

    /** A direct purge marks the account through Accounts once, in the transaction that admits its erasure. */
    @Test
    void shouldMarkTheAccountThroughAccountsOnceWhenADirectPurgeAdmitsItsErasure() {
        eraseOnlyTheAccountAndItsNamespaces();
        long accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Purged directly")).getId());
        var bean = beans.getBean(AccountDeletion.class);
        var marks = new ArrayList<String>();
        var recording = new AccountDeletion() {
            @Override
            public void softDelete(Long id) {
                marks.add("softDelete " + id);
                bean.softDelete(id);
            }

            @Override
            public void startErasure(long id) {
                marks.add("startErasure " + id);
                bean.startErasure(id);
            }

            @Override
            public void startErasureOnce(long id) {
                marks.add("startErasureOnce " + id);
                bean.startErasureOnce(id);
            }
        };

        ErasureFixtures.eraseAccount(
                erasure().accounts(recording).firstLook(Duration.ZERO).build(), accountId);

        assertThat(marks).containsExactly("startErasureOnce " + accountId);
        var tombstone = accounts.findById(accountId).orElseThrow();
        assertThat(tombstone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getDeletedAt())
                .as("the mark set the deletion time")
                .isNotNull();
    }

    private String freshAccountExport(long accountId) {
        long exportId = Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(accountId);
            return accountExports.save(new AccountExport(accountId)).getId();
        }));
        exportWorker.generate(exportId, accountId);
        var export = Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(accountId);
            return accountExports.findByIdAndAccountId(exportId, accountId).orElseThrow();
        }));
        assertThat(export.getStatus()).isEqualTo(AccountExport.Status.READY);
        return new String(Objects.requireNonNull(export.getPayload()), StandardCharsets.UTF_8);
    }

    @Test
    void shouldExportAndEraseAnOidcAccountWithoutTouchingTheSameSubjectAtAnotherIssuerOnTheHost() {
        eraseOnlyTheAccountAndItsNamespaces();
        var administrator = new Account("OIDC erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        // An issuer can have a path, and its subject is an opaque string that two issuers can both use.
        String subject = "ada";
        String host = "https://" + Unique.name("login") + ".example.test";
        var school = IdentityProviderFixtures.provider(providers, IdentityProviderType.OIDC, host + "/realms/school");
        var other = IdentityProviderFixtures.provider(providers, IdentityProviderType.OIDC, host + "/realms/other");
        long erased = linkedAccount("OIDC person", school, subject);
        long kept = linkedAccount("Same subject at another issuer", other, subject);
        var figma = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.FIGMA, "https://" + Unique.name("figma") + ".example.test");
        link(accounts.findById(erased).orElseThrow(), figma, "figma-42", null);
        long neighbour = linkedAccount("Other member at Figma", figma, "figma-43");

        assertThat(freshAccountExport(erased)).contains("OIDC");

        var preview = personData.preview(administratorId, erased, List.of());
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        eraseAsPreviewed(preview.request().getId());

        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(links.findByAccount_Id(erased)).isEmpty();
        assertThat(removals.isRemoved(Objects.requireNonNull(school.getId()), subject, null))
                .isTrue();
        assertThat(removals.isRemoved(Objects.requireNonNull(other.getId()), subject, null))
                .isFalse();
        assertThat(removals.removedAccounts(Set.of(kept))).isEmpty();
        assertThat(links.findByAccount_Id(kept))
                .extracting(Identity::getProviderUserKey)
                .containsExactly(subject);
        assertThat(removals.isRemoved(Objects.requireNonNull(figma.getId()), "figma-42", null))
                .isTrue();
        assertThat(removals.isRemoved(Objects.requireNonNull(figma.getId()), "figma-43", null))
                .isFalse();
        assertThat(links.findByAccount_Id(neighbour))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("figma-43");
    }

    private long linkedAccount(String name, IdentityProvider issuer, String subject) {
        var account = accounts.saveAndFlush(new Account(name));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(issuer.getId()));
        identity.setProviderUserKey(subject);
        links.saveAndFlush(identity);
        return Objects.requireNonNull(account.getId());
    }

    @Test
    void shouldCompleteAnErasureAdmittedBeforeALiveStoreWasAdded() {
        eraseOnly("team_advice_revision", "team_message", "resource_reader", "account");
        var admin = new Account("Rolling upgrade erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long subject = Objects.requireNonNull(accounts.saveAndFlush(new Account("Subject of an in-flight erasure"))
                .getId());
        var preview = personData.preview(adminId, subject, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, adminId, true, false);

        // An older replica had the same scope and admission hold, with no keys of these stores in its inventory.
        var oldSelection =
                mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
        oldSelection.remove(List.of("team_advice_revision", "team_message", "resource_reader"));
        jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", oldSelection.toString(), id);

        ErasureFixtures.run(personData, id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldKeepTheErasurePreviewValidAfterReplayRetentionDeletesTheRow() {
        eraseOnly("provider_event", "provider_event_replay", "account");
        Account administrator = new Account("Replay erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person with a replay")).getId());
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("replayed-retention")));
        String delivery = inboxArrival(workspace.getId(), IntegrationKind.GITHUB, "https://github.com", "owner", "{}");
        // The retention reads every workspace, so this event ended years before the events of other tests.
        jdbc.update(
                "UPDATE provider_event SET replayed_by=?,state='DONE',ended_at=clock_timestamp()-interval '4000 days'"
                        + " WHERE delivery_key=?",
                person,
                delivery);
        var preview = personData.preview(administratorId, person, List.of());
        Instant cutoff = Instant.now().minus(3000, ChronoUnit.DAYS);
        providerEvents.deleteEnded(cutoff, cutoff);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, delivery))
                .isZero();
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        ErasureFixtures.run(personData, preview.request().getId());
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** The person at one provider, with a delivery that names them and one of the same team that does not. */
    private record Sender(
            IntegrationKind kind, String origin, String team, PersonIdentity identity, String body, String otherBody) {}

    private Sender sender(IntegrationKind kind) {
        String origin = kind == IntegrationKind.SLACK
                ? "https://slack.com"
                : "https://" + Unique.name("inbox") + ".example.test";
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.valueOf(kind.name()), origin);
        String team = "T" + Unique.id();
        boolean numbered = kind == IntegrationKind.GITHUB || kind == IntegrationKind.GITLAB;
        String subject = numbered ? "42" : "U" + Unique.id();
        String body = mapper.writeValueAsString(
                switch (kind) {
                    case GITHUB -> Map.of("sender", Map.of("id", 42, "login", "person"), "text", "private");
                    case GITLAB ->
                        Map.of("user_id", 42, "object_attributes", Map.of("author_id", 42), "text", "private");
                    default -> Map.of("user", subject, "text", "private");
                });
        return new Sender(
                kind,
                origin,
                team,
                new PersonIdentity(
                        Objects.requireNonNull(provider.getId()), subject, kind == IntegrationKind.SLACK ? team : null),
                body,
                kind == IntegrationKind.SLACK ? body : "{}");
    }

    /** One request erases the person at the four providers, so each provider's rows are asserted by its name. */
    private void eraseArrivals(boolean resume) {
        eraseOnly("provider_event", "provider_event_replay");
        var administrator = new Account("Inbox erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var first = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("inbox-erasure-first")));
        var second =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("inbox-erasure-second")));
        var senders = Stream.of(
                        IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK, IntegrationKind.OUTLINE)
                .map(this::sender)
                .toList();
        Map<String, String> erased = new LinkedHashMap<>();
        Map<String, String> kept = new LinkedHashMap<>();
        for (var sender : senders) {
            erased.put(sender.kind() + " before the preview", arrival(first, sender));
            kept.put(
                    sender.kind() + " of another source",
                    inboxArrival(
                            second.getId(),
                            sender.kind(),
                            "https://another-source.example.test",
                            sender.team(),
                            sender.body()));
            kept.put(
                    sender.kind() + " of another team",
                    inboxArrival(
                            second.getId(), sender.kind(), sender.origin(), "T" + Unique.id(), sender.otherBody()));
        }
        var preview = personData.preview(
                administratorId, null, senders.stream().map(Sender::identity).toList());
        UUID request = preview.request().getId();
        for (var sender : senders) erased.put(sender.kind() + " before the admission", arrival(second, sender));
        personData.requestErasure(request, administratorId, true, false);
        for (var sender : senders) erased.put(sender.kind() + " after the admission", arrival(first, sender));
        if (resume) {
            // The inbox step committed, then a later store failed. Recovery must run the live predicate again.
            erased.values()
                    .forEach(delivery -> jdbc.update("DELETE FROM provider_event WHERE delivery_key=?", delivery));
            String completed = mapper.writeValueAsString(Map.of(
                    "provider_event", new PersonDataStoreReceipt(erased.size(), Instant.now(), administratorId)));
            jdbc.update(
                    "UPDATE person_data_request SET"
                            + " state='FAILED',failure_code='STORE_ERASURE_FAILED',completed_json=? WHERE id=?",
                    completed,
                    request);
            for (var sender : senders) erased.put(sender.kind() + " before the resume", arrival(second, sender));
            personData.requestErasure(request, administratorId, true, false);
        }
        ErasureFixtures.run(personData, request);
        var erasedRequest = personData.get(request).request();
        assertThat(erasedRequest.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, erasedRequest.getCompletedJson())
                        .get("provider_event"))
                .isEqualTo(erased.size());
        assertThat(stored(erased)).as("deliveries that name the person").isEmpty();
        assertThat(stored(kept)).as("deliveries of others").containsExactlyInAnyOrderElementsOf(kept.keySet());
    }

    /** The names of the deliveries that still have a row. */
    private List<String> stored(Map<String, String> deliveries) {
        return deliveries.entrySet().stream()
                .filter(delivery -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM provider_event WHERE delivery_key=?)",
                        Boolean.class,
                        delivery.getValue())))
                .map(Map.Entry::getKey)
                .toList();
    }

    private String arrival(Workspace workspace, Sender sender) {
        return inboxArrival(workspace.getId(), sender.kind(), sender.origin(), sender.team(), sender.body());
    }

    private String inboxArrival(long workspace, IntegrationKind kind, String origin, String team, String body) {
        String delivery = UUID.randomUUID().toString();
        String provider = kind.name().toLowerCase(Locale.ROOT);
        providerEvents.store(List.of(new InboxArrivals.Arrival(
                workspace,
                kind,
                provider + "." + team + ".channel.message",
                delivery,
                false,
                Map.of(ProviderEvent.SOURCE_SERVER_URL, origin),
                body.getBytes(StandardCharsets.UTF_8))));
        return delivery;
    }

    @Test
    void shouldEraseAccountChoicesAndDerivedProofBeforeMembershipWhenTheAccountDeletesItself() {
        eraseOnlyReviewsAnd();
        var provider = ownGitLab("self-erasure");
        var actor = users.saveAndFlush(TestUserFactory.createUser(42L, "self-erasure", provider));
        var account = accountFor(actor);
        long accountId = Objects.requireNonNull(account.getId());
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(account);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("self-erasure")));
        var work = modelFixtures.work(workspace, "self-erasure-practice", "scm.pull_request", 42L);
        var result = modelFixtures.result(work, accountId, "Personal result");
        var feedback = modelFixtures.feedback(
                result, FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, "Personal feedback");
        ErasureFixtures.eraseAccount(personData, accountId);
        var tombstone = accounts.findById(accountId).orElseThrow();
        assertThat(tombstone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getAiChoice()).isNull();
        assertThat(tombstone.getAiChoiceWording()).isNull();
        assertThat(tombstone.getAiChoiceAt()).isNull();
        assertThat(tombstone.isFeedbackDeliveryEnabled()).isFalse();
        assertThat(practiceResultRepository.findById(result.getId())).isEmpty();
        assertThat(feedbackRepository.findById(feedback.getId())).isEmpty();
        assertThat(memberships.findById_AccountId(accountId)).isEmpty();
        assertThat(links.findByAccount_Id(accountId)).isEmpty();
        assertThat(removals.removedAccounts(Set.of(accountId))).containsExactly(accountId);
        assertThat(removals.isRemoved(Objects.requireNonNull(provider.getId()), "42", null))
                .isTrue();
    }

    /**
     * No sweep runs here: the purge follows the committed deletion on its own. It is the application's, so it erases
     * every store. It waits for the transactions of other tests, and the test then goes on with the pass that it began.
     */
    @Test
    void shouldPurgeAnAccountAndRecordItOutsideTheDatabaseAsSoonAsItsOwnerDeletesIt() {
        var person = new Account("Grace Hopper");
        person.setPrimaryEmail(Unique.name("grace") + "@example.com");
        person = accounts.saveAndFlush(person);
        long id = Objects.requireNonNull(person.getId());
        link(person, ownGitLab("owner-deletion"), "42", null);

        try (var records = new LogCapture(AccountDeletionRecord.class)) {
            accountService.softDelete(id);

            // The operator keeps and queries the record as shipped, so assert its JSON, not the Logback event.
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(records.encoded().stream()
                                    .map(record -> mapper.readTree(record).get("context"))
                                    .filter(context -> context.at("/event/name")
                                            .asString("")
                                            .equals("account.deleted"))
                                    .filter(context -> context.at("/account/id").asLong() == id)
                                    .toList())
                            .singleElement()
                            .satisfies(context -> assertThat(
                                            context.at("/account/id").isNumber())
                                    .isTrue()));
        }

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ErasureFixtures.goOnPastOpenWrites(personData, id);
            // A row that another test holds ends a pass early. The hourly sweep goes on with it, and none runs here.
            jdbc.queryForList(
                            "SELECT id FROM person_data_request WHERE state = 'ERASING'"
                                    + " AND scope_json::jsonb ->> 'accountId' = ?",
                            UUID.class,
                            Long.toString(id))
                    .forEach(personData::run);
            assertThat(accounts.findById(id).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        });
        assertThat(accounts.findById(id).orElseThrow().getPrimaryEmail()).isNull();
        assertThat(links.findByAccount_Id(id)).isEmpty();
    }

    @Test
    void shouldRedactTheAuditRowsOfTheErasedUserAndDeleteOnlyTheirProductSubmissions() {
        eraseOnly("user", "identity", "auth_event", "product_feedback", "account");
        var erased = accounts.saveAndFlush(new Account("Erased User"));
        long erasedId = Objects.requireNonNull(erased.getId());
        long operator = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Operator")).getId());
        // The erased user is the subject of the first event, and the impersonator (acting_account_id) in the second,
        // which is about a different account: both must be redacted.
        long subject = authEvent(erasedId, null, "LOGIN", "203.0.113.7", "UA-A", "{\"x\":1}");
        long impersonator =
                authEvent(operator, erasedId, "IMPERSONATION_BEGIN", "198.51.100.9", "UA-B", "{\"reason\":\"abuse\"}");
        // An operator viewed the erased user before that user signed in, so only the identity linked later names them.
        var provider = ownGitLab("viewed-people");
        var viewed = users.saveAndFlush(TestUserFactory.createUser(42L, "viewed-erased", provider));
        var retained = users.saveAndFlush(TestUserFactory.createUser(84L, "viewed-retained", provider));
        long viewOfTheErased = userView(operator, viewed, "{\"reason\":\"Before sign-in\"}");
        long viewOfAnother = userView(operator, retained, "{\"reason\":\"Another user\"}");
        link(erased, provider, "42", null);
        UUID erasedFeedback = productFeedback(erasedId);
        UUID retainedFeedback = productFeedback(operator);

        ErasureFixtures.eraseAccount(personData, erasedId);

        var rows = jdbc.queryForList(
                "SELECT event_type, result, ip_inet, user_agent, details FROM auth_event WHERE id IN (?,?)",
                subject,
                impersonator);
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.get("ip_inet")).as("IP redacted").isNull();
            assertThat(row.get("user_agent")).as("UA redacted").isNull();
            assertThat(row.get("details")).as("details redacted").isNull();
            assertThat(row.get("event_type")).as("skeleton kept").isNotNull();
            assertThat(row.get("result")).as("skeleton kept").isNotNull();
        });
        assertThat(jdbc.queryForObject(
                        "SELECT details::text FROM auth_event WHERE id = ?", String.class, viewOfTheErased))
                .as("the view of the erased user")
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT details::text FROM auth_event WHERE id = ?", String.class, viewOfAnother))
                .as("the view of another user")
                .contains("Another user");
        assertThat(jdbc.queryForList(
                        "SELECT id FROM product_feedback WHERE id IN (?, ?)",
                        UUID.class,
                        erasedFeedback,
                        retainedFeedback))
                .as("the erased account's feedback is gone and another account's is untouched")
                .containsExactly(retainedFeedback);
        assertThat(accounts.findById(erasedId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    private UUID productFeedback(long accountId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO product_feedback (id, account_id, kind, message, app_version,"
                        + " created_at, submission_minute) VALUES (?, ?, 'FEEDBACK', 'Personal"
                        + " submission', 'test', now(), now())",
                id,
                accountId);
        return id;
    }

    private long userView(long actingAccountId, User viewed, String details) {
        long id = Unique.id();
        jdbc.update(
                "INSERT INTO auth_event (id, occurred_at, acting_account_id, viewed_actor_id,"
                        + " event_type, result, details) VALUES (?, now(), ?, ?, 'USER_VIEW',"
                        + " 'SUCCESS', CAST(? AS jsonb))",
                id,
                actingAccountId,
                viewed.getId(),
                details);
        return id;
    }

    private long authEvent(
            long accountId,
            @Nullable Long actingAccountId,
            String eventType,
            String ip,
            String userAgent,
            String details) {
        long id = Unique.id();
        jdbc.update(
                "INSERT INTO auth_event (id, occurred_at, account_id, acting_account_id,"
                        + " event_type, result, ip_inet, user_agent, details) VALUES (?, now(), ?, ?,"
                        + " ?, 'SUCCESS', CAST(? AS inet), ?, CAST(? AS jsonb))",
                id,
                accountId,
                actingAccountId,
                eventType,
                ip,
                userAgent,
                details);
        return id;
    }

    @Test
    void shouldEraseThePersonsPracticeAuthorshipRateLimitsAndPurgedNamespaceWhenAnAdministratorErasesThem() {
        eraseOnly("practice_version", "auth_rate_limit_bucket", "user", "identity", "installation_account", "account");
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        long otherId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Other")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("practice-author")));
        var github = IdentityProviderFixtures.gitHub(providers);
        String login = Unique.name("target-login");
        String writtenLogin = login.replace("target-login", "Target-Login");
        String personalSlug = Unique.slug("personal-install");
        long nativeId = Unique.id();
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        long personalInstallation = installation(personalSlug, writtenLogin, AccountType.USER);
        long activeInstallation = installation(Unique.slug("active-personal"), login, AccountType.USER);
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE slug=?", personalSlug);
        // The slug that the login names, which an earlier slug of the workspace was.
        jdbc.update("INSERT INTO workspace_slug_reservation(slug) VALUES (?) ON CONFLICT DO NOTHING", login);
        // Neither an organization of the same name nor another person's installation is the person's.
        installation(Unique.slug("org-install"), login, AccountType.ORG);
        installation(Unique.slug("other-install"), Unique.name("other-login"), AccountType.USER);
        long authored = authoredVersion(workspace, "target-authored", targetId);
        long otherAuthored = authoredVersion(workspace, "other-authored", otherId);
        List<String> targetBuckets = List.of("review-request:acct:" + targetId, "export:acct:" + targetId);
        List<String> keptBuckets = List.of(
                "review-request:acct:" + otherId,
                "review-request:acct:" + targetId + "0000000",
                "review-request:ip:" + Unique.name("192.0.2.7"));
        for (String bucket :
                Stream.concat(targetBuckets.stream(), keptBuckets.stream()).toList())
            jdbc.update(
                    "INSERT INTO auth_rate_limit_bucket(id, state, expires_at) VALUES (?, ?, ?)",
                    bucket,
                    new byte[] {1},
                    Long.MAX_VALUE);

        var preview = personData.preview(administratorId, targetId, List.of());
        UUID requestId = preview.request().getId();
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("practice_version"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asLong()).isEqualTo(authored);
                    assertThat(row.path("created_by_account_id").asLong()).isEqualTo(targetId);
                });
        assertThat(export.path("stores").path("auth_rate_limit_bucket"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(targetBuckets);
        assertThat(export.path("stores").path("auth_rate_limit_bucket").toString())
                .doesNotContain("state");
        assertThat(export.path("stores").path("installation_account"))
                .allSatisfy(row -> assertThat(row.hasNonNull("account_id"))
                        .as("an installation of the app is not the account")
                        .isFalse())
                .extracting(row ->
                        row.path("id").asLong() + " " + row.path("display_name").asString())
                .containsExactlyInAnyOrder(personalInstallation + " " + writtenLogin, activeInstallation + " " + login);

        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        String author = "SELECT created_by_account_id FROM practice_version WHERE id=?";
        assertThat(jdbc.queryForObject(author, Long.class, authored)).isNull();
        assertThat(jdbc.queryForObject(author, Long.class, otherAuthored)).isEqualTo(otherId);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM practice p JOIN practice_version v ON v.id=p.current_version_id"
                                + " WHERE v.id=? AND v.definition IS NOT NULL",
                        Long.class,
                        authored))
                .as("the shared practice keeps its definition")
                .isOne();
        assertThat(jdbc.queryForList("SELECT id FROM auth_rate_limit_bucket", String.class))
                .doesNotContainAnyElementsOf(targetBuckets)
                .containsAll(keptBuckets);
        var erased = jdbc.queryForMap(
                "SELECT w.id, w.slug, w.display_name, w.account_login, c.display_name AS connection_name,"
                        + " (c.config->'orgLogin') IS NOT NULL AS has_login FROM connection c JOIN workspace w ON"
                        + " w.id=c.workspace_id WHERE c.id=?",
                personalInstallation);
        String erasedSlug = "erased-" + erased.get("id");
        assertThat(erased)
                .as("the purged personal workspace keeps no login")
                .containsEntry("slug", erasedSlug)
                .containsEntry("display_name", "Erased workspace")
                .containsEntry("connection_name", "Erased connection")
                .containsEntry("has_login", false);
        assertThat(erased.toString()).doesNotContainIgnoringCase(login);
        assertThat(erased).containsEntry("account_login", erasedSlug);
        assertThat(jdbc.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
                .doesNotContain(personalSlug, login)
                .contains(
                        namespaceReservations.slugToken(personalSlug),
                        namespaceReservations.slugToken(login),
                        erasedSlug);
        assertThat(workspaceSlugs.isAvailable(personalSlug))
                .as("the erased slug stays reserved")
                .isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT display_name FROM connection WHERE id=?", String.class, activeInstallation))
                .as("an active personal workspace keeps its login as its namespace")
                .isEqualTo(login);
    }

    /**
     * The person's own workspace still existed when the installation step ran, so the step left it to its purge. It is
     * purged while the request is stopped. The purge takes the login, and the Resume completes the erasure (#5258,
     * #6172).
     */
    @Test
    void shouldEraseTheLoginOfAWorkspacePurgedWhileTheRequestWasStopped() {
        eraseOnlyTheAccountAndItsNamespaces();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = IdentityProviderFixtures.gitHub(providers);
        String login = Unique.name("stopped-login");
        String slug = Unique.slug("stopped-kept");
        long nativeId = Unique.id();
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        long kept = installation(slug, login, AccountType.USER);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        // The installation step runs while the workspace exists, then a later store fails.
        runStoppingAtTheAccountStep(requestId, targetId);
        workspaceLifecycle.purgeWorkspace(slug);

        personData.requestErasure(requestId, administratorId, false, false);
        ErasureFixtures.run(personData, requestId);

        var request = personData.get(requestId).request();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, request.getCompletedJson())
                        .get("installation_account"))
                .as("the purge erased the namespace, not the step")
                .isZero();
        assertThat(namespace(kept))
                .as("the purged workspace keeps no login")
                .containsEntry("account_login", "erased-" + namespace(kept).get("id"))
                .containsEntry("erased", true)
                .containsEntry("awaiting", 0L);
    }

    /**
     * A person's purged workspace whose names look erased, chosen by the person, and one whose connection has no name.
     * Users choose a workspace's names, so the erasure trusts none of them: both lose the login (#5258).
     */
    @Test
    void shouldEraseAPurgedWorkspaceWhoseNamesLookErased() {
        eraseOnlyTheAccountAndItsNamespaces();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = IdentityProviderFixtures.gitHub(providers);
        long lookalike =
                installation(Unique.slug("lookalike-pending"), Unique.name("lookalike-pending"), AccountType.USER);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, lookalike));
        String chosen = "erased-" + workspaceId + "-x";
        jdbc.update(
                "UPDATE workspace SET slug=?, account_login=?, display_name='Erased workspace', status='PURGED'"
                        + " WHERE id=?",
                chosen,
                chosen,
                workspaceId);
        jdbc.update("UPDATE connection SET display_name=? WHERE id=?", chosen, lookalike);
        long unnamed = installation(Unique.slug("unnamed-connection"), chosen, AccountType.USER);
        jdbc.update("UPDATE connection SET display_name=NULL WHERE id=?", unnamed);
        jdbc.update(
                "UPDATE workspace w SET status='PURGED' FROM connection c WHERE c.workspace_id=w.id AND c.id=?",
                unnamed);
        long nativeId = Unique.id();
        users.saveAndFlush(TestUserFactory.createUser(nativeId, chosen, github));
        link(target, github, Long.toString(nativeId), null);

        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);

        var request = personData.get(requestId).request();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, request.getCompletedJson())
                        .get("installation_account"))
                .isEqualTo(2L);
        for (long connection : List.of(lookalike, unnamed)) {
            var workspace = jdbc.queryForMap(
                    "SELECT w.slug, w.account_login, c.display_name AS connection_name FROM connection c"
                            + " JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                    connection);
            assertThat(workspace.get("account_login"))
                    .as("the purged workspace keeps no login")
                    .isNotEqualTo(chosen)
                    .isEqualTo(workspace.get("slug"));
            assertThat(workspace.get("connection_name")).isEqualTo("Erased connection");
        }
    }

    /**
     * A person's login can itself be the name that would replace it, also in another case or as GitLab writes it
     * ({@code erased_<id>} labels to {@code erased-<id>}). The erased workspace then takes the next free name, so its
     * slug, login and connection name keep no form of the person's login (#6172).
     */
    @ParameterizedTest
    @ValueSource(strings = {"erased-%d", "Erased-%d", "erased_%d"})
    void shouldNeverReplaceAPurgedNamespaceWithThePersonsOwnLogin(String loginFormat) {
        eraseOnlyTheAccountAndItsNamespaces();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = IdentityProviderFixtures.gitHub(providers);
        long connection = installation(Unique.slug("own-name"), Unique.name("placeholder-login"), AccountType.USER);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = loginFormat.formatted(workspaceId);
        jdbc.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        jdbc.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
        long nativeId = Unique.id();
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();

        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);

        var request = personData.get(requestId).request();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, request.getCompletedJson())
                        .get("installation_account"))
                .isEqualTo(1L);
        var erased = jdbc.queryForMap(
                "SELECT w.slug, w.account_login, c.display_name AS connection_name FROM connection c"
                        + " JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                connection);
        assertThat(erased).containsEntry("connection_name", "Erased connection");
        String label = workspaceSlugs.label(login);
        assertThat(List.of(erased.get("slug"), erased.get("account_login")))
                .as("no name keeps the person's login, in any case or as a slug label")
                .allSatisfy(name -> {
                    assertThat(String.valueOf(name)).startsWith("erased-" + workspaceId + "-");
                    assertThat(String.valueOf(name)).isNotEqualToIgnoringCase(login);
                    assertThat(workspaceSlugs.label(String.valueOf(name))).isNotEqualTo(label);
                });
    }

    /**
     * The slug that the person's login names can be another workspace's current slug. The erasure moves the
     * reservations of the erased namespace to keyed tokens, but that slug keeps its plain reservation: it names the
     * other workspace (#6172).
     */
    @Test
    void shouldKeepThePlainReservationOfAnotherWorkspacesSlugThatTheLoginNames() {
        eraseOnlyTheAccountAndItsNamespaces();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = IdentityProviderFixtures.gitHub(providers);
        String ownedSlug = Unique.slug("owned-name");
        String login = ownedSlug.replace("owned-name", "Owned-Name");
        String installedSlug = Unique.slug("owned-name-install");
        long nativeId = Unique.id();
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        long other = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(ownedSlug))
                .getId());
        jdbc.update("INSERT INTO workspace_slug_reservation(slug) VALUES (?) ON CONFLICT DO NOTHING", ownedSlug);
        installation(installedSlug, login, AccountType.USER);
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE slug=?", installedSlug);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();

        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, other))
                .isEqualTo(ownedSlug);
        assertThat(jdbc.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
                .as("the other workspace's slug keeps its plain reservation; the erased slug moved to a token")
                .contains(ownedSlug, namespaceReservations.slugToken(installedSlug))
                .doesNotContain(installedSlug, namespaceReservations.slugToken(ownedSlug));
    }

    /** The GitHub connection of a personal workspace, and the login and the ID of the account that it is installed on. */
    private record Installation(long connection, String slug, String login, long accountId) {}

    /** The person erased, and their personal workspace installed with one GitHub connection. */
    private Installation erasableInstallation(String name) {
        String login = Unique.name(name);
        String slug = login + "-install";
        long nativeId = Unique.id();
        Account target = accounts.saveAndFlush(new Account("Target"));
        var github = IdentityProviderFixtures.gitHub(providers);
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        erasedAccount = Objects.requireNonNull(target.getId());
        return new Installation(installation(slug, login, AccountType.USER), slug, login, nativeId);
    }

    private long erasedAccount;

    private UUID previewErasure() {
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID requestId = personData
                .preview(administratorId, erasedAccount, List.of())
                .request()
                .getId();
        erasingAdministrator = administratorId;
        return requestId;
    }

    private long erasingAdministrator;

    private void eraseAndComplete(UUID requestId) {
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        eraseAsPreviewed(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private Map<String, @Nullable Object> namespace(long connection) {
        return jdbc.queryForMap(
                "SELECT w.id, w.slug, w.account_login, w.display_name, w.namespace_erased_at IS NOT NULL AS erased,"
                        + " w.namespace_erasure_pending_at IS NOT NULL AS pending, c.display_name AS connection_name,"
                        + " (c.config->'orgLogin') IS NOT NULL AS has_login,"
                        + " (SELECT count(*) FROM workspace_namespace_erasure_connection e WHERE e.workspace_id=w.id)"
                        + " AS awaiting FROM connection c JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                connection);
    }

    /**
     * #6172: the person's personal workspace still existed when the erasure ran and completed. The erasure leaves its
     * namespace to the workspace's purge, which removes the login later.
     */
    @Test
    void shouldEraseTheLoginOfAPersonalWorkspacePurgedAfterTheErasureCompleted() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("purged-later");
        long connection = installed.connection();
        UUID requestId = previewErasure();

        eraseAndComplete(requestId);

        assertThat(namespace(connection))
                .as("the live workspace keeps its login and waits for its purge")
                .containsEntry("account_login", installed.login())
                .containsEntry("pending", true)
                .containsEntry("awaiting", 1L)
                .containsEntry("erased", false);

        workspaceLifecycle.purgeWorkspace(installed.slug());

        var erased = namespace(connection);
        String erasedSlug = "erased-" + erased.get("id");
        assertThat(erased)
                .containsEntry("slug", erasedSlug)
                .containsEntry("account_login", erasedSlug)
                .containsEntry("display_name", "Erased workspace")
                .containsEntry("connection_name", "Erased connection")
                .containsEntry("has_login", false)
                .containsEntry("erased", true)
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L);
    }

    /**
     * GitHub reports an installation on the person's account while their request is stopped. The pass removed the login
     * from their row before it stopped, so a Resume cannot find the workspace by it. The purge takes the login, whether
     * or not someone resumes the request.
     */
    @Test
    void shouldEraseTheLoginOfAnInstallationReportedWhileTheRequestWasStopped() {
        var installed = erasableInstallation("installed-meanwhile");
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        runStoppingAtTheAccountStep(requestId, erasedAccount);

        long connection = reportedInstallation(installed.accountId(), installed.login());
        workspaceLifecycle.purgeWorkspace(String.valueOf(namespace(connection).get("slug")));

        assertThat(namespace(connection))
                .containsEntry(
                        "account_login", "erased-" + namespace(connection).get("id"))
                .containsEntry("erased", true);

        eraseAndComplete(requestId);
    }

    /** GitHub reports an installation on the erased person's account after the request ended and dropped its scope. */
    @Test
    void shouldEraseTheLoginOfAnInstallationReportedAfterTheErasureCompleted() {
        var installed = erasableInstallation("installed-later");
        eraseAndComplete(previewErasure());

        long connection = reportedInstallation(installed.accountId(), installed.login());

        assertThat(namespace(connection))
                .as("the live workspace keeps its login and waits for its purge")
                .containsEntry("account_login", installed.login())
                .containsEntry("pending", true)
                .containsEntry("awaiting", 1L);

        workspaceLifecycle.purgeWorkspace(String.valueOf(namespace(connection).get("slug")));

        var erased = namespace(connection);
        assertThat(erased)
                .containsEntry("slug", "erased-" + erased.get("id"))
                .containsEntry("account_login", "erased-" + erased.get("id"))
                .containsEntry("display_name", "Erased workspace")
                .containsEntry("connection_name", "Erased connection")
                .containsEntry("erased", true);
    }

    /** A login is free after a rename, so another person can have the login that an erased person had. */
    @Test
    void shouldKeepTheLoginOfAnotherPersonWhoTookTheLoginOfAnErasedPerson() {
        var installed = erasableInstallation("taken-over");
        eraseAndComplete(previewErasure());

        long connection = reportedInstallation(Unique.id(), installed.login());
        workspaceLifecycle.purgeWorkspace(String.valueOf(namespace(connection).get("slug")));

        assertThat(namespace(connection))
                .containsEntry("account_login", installed.login())
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L)
                .containsEntry("erased", false);
    }

    /** The settings of a token connection hold the provider's ID of the person's account, which names the login. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseTheAccountIdThatATokenConnectionOfAPurgedPersonalWorkspaceStores(boolean purgedFirst) {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("token-account");
        long connection = installed.connection();
        String slug = installed.slug();
        String accountId = Long.toString(installed.accountId());
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, installed.accountId()));
        connections.saveAndFlush(token);
        String settings = "SELECT config::text FROM connection WHERE id=?";
        assertThat(jdbc.queryForObject(settings, String.class, connection)).contains(accountId);
        if (purgedFirst) workspaceLifecycle.purgeWorkspace(slug);
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("account_id").asString()).isEqualTo(accountId));

        eraseAndComplete(requestId);
        if (!purgedFirst) workspaceLifecycle.purgeWorkspace(slug);

        assertThat(namespace(connection)).containsEntry("erased", true);
        assertThat(jdbc.queryForObject(settings, String.class, connection))
                .contains("GITHUB_PAT")
                .doesNotContain(accountId);
    }

    /**
     * GitHub renamed the account, and another person took the login, so the row of the person holds a stand-in. The
     * workspace did not follow, so only the stored ID still names the person.
     */
    @Test
    void shouldFindTheWorkspaceOfARenamedAccountByTheIdThatItsTokenConnectionStores() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("present-login");
        long connection = installed.connection();
        String former = Unique.name("former-login");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, installed.accountId()));
        token.setDisplayName(former);
        connections.saveAndFlush(token);
        jdbc.update(
                "UPDATE workspace SET account_login=? WHERE id=(SELECT workspace_id FROM connection WHERE id=?)",
                former,
                connection);
        jdbc.update("UPDATE \"user\" SET login='RENAMED_'||id WHERE native_id=4545");
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("id").asLong()).isEqualTo(connection));

        eraseAndComplete(requestId);
        workspaceLifecycle.purgeWorkspace(installed.slug());

        assertThat(namespace(connection))
                .containsEntry("connection_name", "Erased connection")
                .containsEntry("erased", true);
    }

    /** The former owner of the login renamed their account, and the person of this request took the login. */
    @Test
    void shouldLeaveTheWorkspaceOfAnotherAccountThatHadThePersonsLogin() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("taken-login");
        long connection = installed.connection();
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, Unique.id()));
        connections.saveAndFlush(token);
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account")).isEmpty();

        eraseAndComplete(requestId);

        assertThat(namespace(connection))
                .containsEntry("account_login", installed.login())
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L);
    }

    /** The app is installed again on the live workspace after the erasure completed, which gives it a new connection. */
    @Test
    void shouldEraseAConnectionThatCameAfterTheRequestAtThePurge() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("installed-again");
        long before = installed.connection();
        eraseAndComplete(previewErasure());
        jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", before);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, before));
        var again =
                new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(installed.accountId(), null));
        again.setDisplayName(installed.login());
        long after = Objects.requireNonNull(connections.saveAndFlush(again).getId());

        workspaceLifecycle.purgeWorkspace(installed.slug());

        assertThat(jdbc.queryForList(
                        "SELECT display_name FROM connection WHERE id IN (?, ?)", String.class, before, after))
                .containsExactly("Erased connection", "Erased connection");
    }

    @Test
    void shouldExportTheAccountIdBesideAConnectionThatThisVersionCannotRead() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("token-beside");
        long connection = installed.connection();
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, installed.accountId()));
        connections.saveAndFlush(token);
        jdbc.update(
                "INSERT INTO connection(workspace_id, kind, credentials_associated_data, state, config)"
                        + " SELECT workspace_id, 'FIGMA', 'unreadable', 'ACTIVE', '{\"mode\":\"FIGMA\"}'"
                        + " FROM connection WHERE id=?",
                connection);

        try {
            var export = PersonDataBundles.of(
                    personData, Objects.requireNonNull(transactions.getTransactionManager()), previewErasure());

            assertThat(export.path("stores").path("installation_account"))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.path("id").asLong()).isEqualTo(connection);
                        assertThat(row.path("account_id").asString()).isEqualTo(Long.toString(installed.accountId()));
                    });
        } finally {
            ConnectionFixtures.deleteUnreadable(jdbc, token.getWorkspaceId());
        }
    }

    /** #6172: a row key names the workspace too, so a connection deleted before the step still marks it. */
    @Test
    void shouldLeaveTheWorkspaceOfAConnectionDeletedBeforeTheStepToItsPurge() {
        eraseOnlyTheAccountAndItsNamespaces();
        var installed = erasableInstallation("deleted-connection");
        long connection = installed.connection();
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        jdbc.update("DELETE FROM connection WHERE id=?", connection);

        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        workspaceLifecycle.purgeWorkspace(installed.slug());

        assertThat(jdbc.queryForMap(
                        "SELECT account_login, namespace_erased_at IS NOT NULL AS erased FROM workspace WHERE id=?",
                        workspaceId))
                .containsEntry("account_login", "erased-" + workspaceId)
                .containsEntry("erased", true);
    }

    /** #6172: the step renames a workspace once; running it again over the same rows changes nothing. */
    @Test
    void shouldRenameAnErasedWorkspaceOnlyOnce() {
        eraseOnlyTheAccountAndItsNamespaces();
        long connection = erasableInstallation("renamed-once").connection();
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
        UUID requestId = previewErasure();
        eraseAndComplete(requestId);
        var first = namespace(connection);
        var store = registry.stores().stream()
                .filter(candidate -> candidate.store().equals("installation_account"))
                .findFirst()
                .orElseThrow();
        var selection = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                Map.of("id", Long.toString(connection), "workspace_id", Long.toString(workspaceId)))));

        Long again =
                transactions.execute(status -> store.erase(selection, new PersonScope(null, List.of(), List.of())));

        assertThat(again).as("nothing left to erase").isZero();
        assertThat(namespace(connection))
                .containsEntry("slug", first.get("slug"))
                .containsEntry("account_login", first.get("account_login"))
                .containsEntry("erased", true);
    }

    /** #6172: a purge with no namespace left for it keeps the login, as before. */
    @Test
    void shouldKeepTheLoginWhenNoErasureLeftTheNamespaceForThePurge() {
        String name = Unique.slug("kept-namespace");
        long connection = installation(name, name, AccountType.USER);

        workspaceLifecycle.purgeWorkspace(name);

        assertThat(namespace(connection)).containsEntry("account_login", name).containsEntry("erased", false);
    }

    /**
     * #6172: a purge holds the workspace while the erasure's step runs. The step waits for the purge, then finds the
     * workspace purged with nothing left for it, and erases the namespace itself, once.
     */
    @Test
    void shouldEraseTheNamespaceOnceWhenAPurgeHoldsTheWorkspaceDuringTheStep() throws Exception {
        eraseOnlyTheAccountAndItsNamespaces();
        long connection = erasableInstallation("held-by-purge").connection();
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        ErasureFixtures.pastTheOpenWrites(jdbc, requestId);
        var purge = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForObject("SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, workspaceId);
            jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
        });
        var pass = CompletableFuture.runAsync(() -> personData.run(requestId), Thread::startVirtualThread);
        purge.commitAfter(pass);
        pass.get(30, TimeUnit.SECONDS);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(namespace(connection))
                .containsEntry("account_login", "erased-" + workspaceId)
                .containsEntry("erased", true)
                .containsEntry("awaiting", 0L);
    }

    /**
     * A Resume that adds a row leaves a namespace that the installation step erased before as it is, so the name it took
     * is no form of the person's login either (#6172).
     */
    @Test
    void shouldNeverTakeThePersonsOwnLoginWhenAResumeRunsTheInstallationStepAgain() {
        eraseOnlyTheAccountAndItsNamespaces();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = IdentityProviderFixtures.gitHub(providers);
        long connection = installation(Unique.slug("own-name"), Unique.name("placeholder-login"), AccountType.USER);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = "erased_%d".formatted(workspaceId);
        jdbc.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        jdbc.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
        long nativeId = Unique.id();
        long userId = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github))
                .getId());
        link(target, github, Long.toString(nativeId), null);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        // The user step runs after the installation step and erases the provider login. It fails once, so the first
        // pass stops after the rename, and the Resume still finds a workspace installed on the login. The trigger
        // matches the row, not a changed login: the step writes 'erased-' || user id, which is the login itself
        // when the user id equals the workspace id (#6688). It stays until the Resume selected the person's rows. The
        // sweep can run at any time, and it would remove the login that finds the added workspace.
        String firstName;
        long added;
        try (var _ = RowTrigger.refusing("\"user\"", "UPDATE", "NEW.id = " + userId)) {
            personData.requestErasure(requestId, administratorId, false, false);
            ErasureFixtures.run(personData, requestId);
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
            firstName = Objects.requireNonNull(
                    jdbc.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, workspaceId));
            added = installation(Unique.slug("own-name-added"), login, AccountType.USER);
            jdbc.update(
                    "UPDATE workspace w SET status='PURGED' FROM connection c WHERE c.workspace_id=w.id AND c.id=?",
                    added);
            personData.requestErasure(requestId, administratorId, false, false);
        }
        ErasureFixtures.run(personData, requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var addedNamespace = jdbc.queryForMap(
                "SELECT w.id, w.account_login FROM connection c JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                added);
        assertThat(addedNamespace.get("account_login"))
                .as("the Resume added the second workspace, and its pass erased it")
                .isEqualTo("erased-" + addedNamespace.get("id"));
        var erased = jdbc.queryForMap(
                "SELECT w.slug, w.account_login FROM connection c JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                connection);
        String label = workspaceSlugs.label(login);
        assertThat(firstName).startsWith("erased-" + workspaceId + "-");
        assertThat(erased.get("slug"))
                .as("the erased namespace is not renamed twice")
                .isEqualTo(firstName);
        assertThat(erased.values())
                .as("the erased namespace keeps no form of the person's login")
                .allSatisfy(name -> {
                    assertThat(String.valueOf(name)).startsWith("erased-" + workspaceId + "-");
                    assertThat(String.valueOf(name)).isNotEqualToIgnoringCase(login);
                    assertThat(workspaceSlugs.label(String.valueOf(name))).isNotEqualTo(label);
                });
        assertThat(jdbc.queryForObject("SELECT display_name FROM connection WHERE id=?", String.class, connection))
                .isEqualTo("Erased connection");
    }

    /** Runs the request's pass. The account step, which runs after the installation step, fails once, so it stops. */
    private void runStoppingAtTheAccountStep(UUID requestId, long accountId) {
        try (var _ =
                RowTrigger.refusing("account", "UPDATE", "NEW.id = " + accountId + " AND NEW.status = 'DELETED'")) {
            ErasureFixtures.run(personData, requestId);
        }
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
    }

    /**
     * GitHub reports an installation on a personal account; returns the connection of the workspace that it gets. An
     * attempt of another test to connect a workspace to GitHub would hold the installation back, so this test sees none.
     */
    private long reportedInstallation(long nativeId, String login) {
        OwnDoubles.use(connectAttempts, mock(OpenConnectAttempts.class));
        var reported = installationBinding.report(
                new InstallationData(
                        900_000L + nativeId, nativeId, login, WorkspaceSetup.AccountType.USER, null, List.of()),
                RepositorySelection.ALL);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM connection WHERE workspace_id=?", Long.class, reported.workspaceId()));
    }

    @Test
    void shouldEraseNotMetResultsAndTheirProblemsWithoutTouchingAnotherPersonsResult() {
        eraseOnlyReviewsAnd();
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long targetId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Target")).getId());
        long otherId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Other")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("privacy-not-met")));
        var targetWork = modelFixtures.work(workspace, "not-met-erased", "scm.pull_request", 42L);
        var targetResult =
                modelFixtures.resultWithProblem(targetWork, targetId, "Result title", "erasure-profile-canary");
        var otherWork = modelFixtures.work(workspace, "not-met-retained", "scm.pull_request", 84L);
        var otherResult =
                modelFixtures.resultWithProblem(otherWork, otherId, "Result title", "preserved-profile-canary");

        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);

        var receipt = personData.get(requestId).request();
        Long remainingResults =
                jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, targetResult.getId());
        Long remainingProblems =
                jdbc.queryForObject("SELECT count(*) FROM problem WHERE result_id=?", Long.class, targetResult.getId());
        assertThat(receipt.getState())
                .as(
                        "erasure failure: %s; result rows=%s; problem rows=%s",
                        receipt.getFailureCode(), remainingResults, remainingProblems)
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(remainingResults).isZero();
        assertThat(remainingProblems).isZero();
        Map<String, Long> erased = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        assertThat(erased).containsEntry("result", 1L).containsEntry("problem", 1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, otherResult.getId()))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM problem WHERE result_id=?", Long.class, otherResult.getId()))
                .isOne();
    }

    @Test
    void shouldRedactAnErasedAdministratorFromMarksAndDecisionsOnAnotherPersonsWorkAndKeepTheHistory() {
        eraseOnlyReviewsAnd();
        Account operator = new Account("Operator");
        operator.setAppRole(Account.AppRole.APP_ADMIN);
        long operatorId = Objects.requireNonNull(accounts.saveAndFlush(operator).getId());
        long deciderId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Decider")).getId());
        long developerId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Developer")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("decision-history")));
        var result = modelFixtures.result(
                modelFixtures.work(workspace, "decided-practice", "scm.pull_request", 71L),
                developerId,
                "Developer result");
        var feedback = modelFixtures.feedback(
                result, FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, "Developer feedback");
        UUID mark = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO result_mark(id, workspace_id, result_id, kind, reason, created_by_id, created_at,
                removed_by_id, removed_at, removal_reason)
            VALUES (?, ?, ?, 'INCORRECT', 'Marked by the developer', ?, now() - interval '1 hour', ?, now(),
                'Decider removal words')
            """, mark, result.getWorkspaceId(), result.getId(), developerId, deciderId);
        UUID decision = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO feedback_decision(id, workspace_id, feedback_id, action, actor_account_id, reason, note,
                content_digest)
            VALUES (?, ?, ?, 'WITHDRAW', ?, 'Decider reason words', 'Decider note words', ?)
            """, decision, result.getWorkspaceId(), feedback.getId(), deciderId, "a".repeat(64));

        var preview = personData.preview(operatorId, deciderId, List.of());
        UUID requestId = preview.request().getId();
        personData.requestErasure(requestId, operatorId, false, false);
        eraseAsPreviewed(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForMap(
                        "SELECT removed_by_id, removal_reason, removed_at IS NOT NULL AS removed, created_by_id"
                                + " FROM result_mark WHERE id=?",
                        mark))
                .containsEntry("removed_by_id", null)
                .containsEntry("removal_reason", "Erased administrator text")
                .containsEntry("removed", true)
                .containsEntry("created_by_id", developerId);
        assertThat(jdbc.queryForMap(
                        "SELECT actor_account_id, reason, note, action, content_digest FROM feedback_decision"
                                + " WHERE id=?",
                        decision))
                .containsEntry("actor_account_id", null)
                .containsEntry("reason", "Erased administrator text")
                .containsEntry("note", null)
                .containsEntry("action", "WITHDRAW")
                .containsEntry("content_digest", "a".repeat(64));
        assertThatThrownBy(() -> jdbc.update("UPDATE feedback_decision SET action='RESTORE' WHERE id=?", decision))
                .as("a history row still refuses an edit that is not the privacy redaction")
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE feedback_decision SET reason='Other words' WHERE id=?", decision))
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE feedback_decision SET note='Other words' WHERE id=?", decision))
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE feedback_decision SET note=NULL, decided_at=now() - interval '1 day' WHERE id=?",
                        decision))
                .as("a redaction cannot change another column")
                .hasMessageContaining("feedback history is append-only");
    }

    @Test
    void shouldPreserveUnconfirmedCopyCustodyUntilExternalRemovalIsConfirmed() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = externalInspectionFixture();
        jdbc.update("UPDATE feedback SET state='UNCONFIRMED' WHERE id=?", fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        assertThat(preview.externalDeliveries())
                .contains(new PersonDataContributor.ExternalDelivery(fixture.workspaceId(), fixture.reviewedWorkUrl()));
        assertThatThrownBy(() ->
                        personData.requestErasure(preview.request().getId(), fixture.administratorId(), false, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("un-deliver runbook");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_copy WHERE feedback_id=?", Long.class, fixture.feedbackId()))
                .isEqualTo(1L);
    }

    /**
     * #5258: Resume finds a copy outside Hephaestus that the request never listed. The administrator's earlier
     * confirmation does not cover it: Resume refuses, names it, and keeps the rebuilt selection, so the request lists it
     * for the next confirmation.
     */
    @Test
    void shouldListACopyFoundOnResumeAndRefuseUntilTheAdministratorConfirmsIt() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = externalInspectionFixture();
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='SELECTION_INCOMPLETE' WHERE id=?",
                request);
        lateCopy(fixture);

        assertThatThrownBy(() -> personData.requestErasure(request, fixture.administratorId(), true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("note-late");

        var listed = personData.get(request);
        assertThat(listed.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(listed.externalDeliveries())
                .contains(new PersonDataContributor.ExternalDelivery(fixture.workspaceId(), "note-late"));
        personData.requestErasure(request, fixture.administratorId(), true, false);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
    }

    /**
     * #6793: a copy that appears after the administrator confirmed the erasure stops it, as one that Resume finds. No
     * store has run then, and the next confirmation covers the copy.
     */
    @Test
    void shouldStopBeforeTheFirstStepForACopyThatAppearedAfterTheAdmission() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = externalInspectionFixture();
        // The fixture's own copy is an unresolved write, which no resume could erase.
        jdbc.update(
                "UPDATE feedback_copy SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-19'"
                        + " WHERE feedback_id=?",
                fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        lateCopy(fixture);

        ErasureFixtures.run(personData, request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(stopped.request().getCompletedJson())
                .as("no store has a receipt")
                .isEqualTo("{}");
        assertThat(stopped.externalDeliveries())
                .contains(new PersonDataContributor.ExternalDelivery(fixture.workspaceId(), "note-late"));

        personData.requestErasure(request, fixture.administratorId(), true, false);
        ErasureFixtures.run(personData, request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: the request froze the copy before its post, so the copy's row was selected but no page listed a comment.
     * The confirmation does not cover the comment.
     */
    @Test
    void shouldStopBeforeTheFirstStepForAFrozenCopyThatWasPostedAfterTheAdmission() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = plannedCopyFixture();
        UUID request = admitWithAPlannedCopy(fixture);
        post(fixture);

        ErasureFixtures.run(personData, request);

        assertStoppedForThePostedCopy(fixture, request);
        personData.requestErasure(request, fixture.administratorId(), true, false);
        ErasureFixtures.run(personData, request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: a page that was open before the post lacks the copy, so a Resume before the second selection refuses it
     * once. The next Resume confirms it, and the second selection does not stop for it again.
     */
    @Test
    void shouldFinishWhenAResumeListedTheFrozenCopyThatWasPostedAfterTheAdmission() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = plannedCopyFixture();
        UUID request = admitWithAPlannedCopy(fixture);
        stopAtTheLimit(request);
        post(fixture);

        assertThatThrownBy(() -> personData.requestErasure(request, fixture.administratorId(), true, false))
                .isInstanceOf(ExternalCopiesFoundOnResume.class)
                .hasMessageContaining("note-19");
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);

        personData.requestErasure(request, fixture.administratorId(), true, false);
        ErasureFixtures.run(personData, request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** #6793: without a record, a Resume compares with what the request lists now, so its confirmation is enough. */
    @Test
    void shouldResumeAStoppedRequestThatAnEarlierReleaseAdmittedWithOneConfirmation() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = plannedCopyFixture();
        post(fixture);
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        jdbc.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);
        stopAtTheLimit(request);

        personData.requestErasure(request, fixture.administratorId(), true, false);
        ErasureFixtures.run(personData, request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: the request stops in its admission, so no pass selects again before a Resume. A row that an open sync
     * commits meanwhile stays for that Resume, also when the sweep runs first.
     */
    @Test
    void shouldCountTheRowOfAnOpenSyncWhenTheRequestWasAdmittedAsStopped() throws Exception {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = plannedCopyFixture();
        jdbc.update(
                "UPDATE feedback_copy SET state='WRITE_STARTED',write_started_at=CURRENT_TIMESTAMP WHERE feedback_id=?",
                fixture.feedbackId());
        long repository = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,pushed_at,visibility)
                VALUES (6793,?,'repo','team/admitted-as-stopped',false,false,false,'https://example.com/repo',now(),
                  'PUBLIC') RETURNING id
                """, Long.class, fixture.providerId()));
        UUID request = personData
                .preview(fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)))
                .request()
                .getId();
        var sync = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "INSERT INTO repository_collaborator(repository_id,user_id,permission)"
                                + " SELECT ?,id,'WRITE' FROM \"user\" WHERE provider_id=? AND native_id=42",
                        repository,
                        fixture.providerId()));
        personData.requestErasure(request, fixture.administratorId(), false, false);
        assertThat(personData.get(request).request().getFailureCode())
                .isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        sync.commitAfter(CompletableFuture.completedFuture(null));

        RestrictedSweeps.of(beans, fixture.providerId(), "42").repairAll();

        // The delivery check proved the copy absent.
        jdbc.update(
                "UPDATE feedback_copy SET state='FAILED',readback='ABSENT' WHERE feedback_id=?", fixture.feedbackId());
        personData.requestErasure(request, fixture.administratorId(), false, false);
        ErasureFixtures.run(personData, request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT (completed_json::jsonb)->'repository_collaborator'->>'count' FROM person_data_request"
                                + " WHERE id=?",
                        String.class,
                        request))
                .as("the request's own receipt counts the late row")
                .isEqualTo("1");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM repository_collaborator WHERE repository_id=?", Long.class, repository))
                .isZero();
    }

    /** An earlier release recorded no confirmed copies, so the administrator confirms a listed copy once more. */
    @Test
    void shouldAskOnceMoreForTheCopiesOfARequestThatAnEarlierReleaseAdmitted() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = plannedCopyFixture();
        post(fixture);
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        jdbc.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);

        ErasureFixtures.run(personData, request);

        assertStoppedForThePostedCopy(fixture, request);
        personData.requestErasure(request, fixture.administratorId(), true, false);
        ErasureFixtures.run(personData, request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void stopAtTheLimit(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='OPEN_WRITES_NOT_ENDED' WHERE id=?",
                request);
    }

    private UUID admitWithAPlannedCopy(ExternalInspectionFixture fixture) {
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        assertThat(preview.copies()).isEmpty();
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), false, false);
        return request;
    }

    private void post(ExternalInspectionFixture fixture) {
        assertThat(jdbc.update(
                        "UPDATE feedback_copy SET state='WRITE_STARTED',write_started_at=CURRENT_TIMESTAMP"
                                + " WHERE feedback_id=? AND state='PLANNED'",
                        fixture.feedbackId()))
                .isOne();
        jdbc.update(
                "UPDATE feedback_copy SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-19'"
                        + " WHERE feedback_id=?",
                fixture.feedbackId());
    }

    private void assertStoppedForThePostedCopy(ExternalInspectionFixture fixture, UUID request) {
        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(stopped.request().getCompletedJson())
                .as("no store has a receipt")
                .isEqualTo("{}");
        assertThat(stopped.request().getListedCopiesJson())
                .as("the record ends with the selection that reads it")
                .isNull();
        assertThat(stopped.externalDeliveries())
                .containsExactly(new PersonDataContributor.ExternalDelivery(fixture.workspaceId(), "note-19"));
    }

    /** A posted copy of the fixture's feedback, whose record committed after the preview and the admission. */
    private void lateCopy(ExternalInspectionFixture fixture) {
        var late = FeedbackIds.copy(fixture.feedbackId(), FeedbackCopyKind.SUMMARY, 1);
        jdbc.update(
                """
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,
                  write_started_at,posted_at,external_ref,created_at)
                VALUES (?,?,?,'SUMMARY',1,'POSTED',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'note-late',CURRENT_TIMESTAMP)
                """,
                late,
                fixture.workspaceId(),
                fixture.feedbackId(),
                late.toString(),
                FeedbackTestMarkers.copyMarker(late));
    }

    @Test
    void shouldRejectAnOldPreviewWhenAProviderCopyReceiptChanges() {
        eraseOnlyFeedbackAndItsCopies();
        var fixture = externalInspectionFixture();
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        jdbc.update(
                "UPDATE feedback_copy SET"
                        + " state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-99'"
                        + " WHERE feedback_id=?",
                fixture.feedbackId());
        assertThatThrownBy(() ->
                        personData.requestErasure(preview.request().getId(), fixture.administratorId(), true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("preview scope changed");
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.PREVIEW);
    }

    @Test
    void shouldDetachTheLedgerRowThatCancellingARunningSelectedJobSettlesWhenErasureRuns() throws Exception {
        eraseOnlyReviewsAnd();
        var provider = ownGitLab("running-usage");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "running-usage", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("running-usage")));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        var work = modelFixtures.work(workspace, "running-usage-" + workspaceId, "scm.pull_request", 42L);
        modelFixtures.result(work, Objects.requireNonNull(accountFor(target).getId()), "Running result");
        UUID jobId = work.job().getId();
        LlmPriceSnapshot price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                11L,
                null,
                new BigDecimal("1.00"),
                new BigDecimal("2.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO);
        ConfigSnapshot snapshot = new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        "https://api.openai.com/v1",
                        "gpt-5",
                        UsageFundingSource.INSTANCE,
                        1L,
                        2L,
                        workspaceId,
                        null,
                        null,
                        price,
                        false),
                null,
                null,
                600);
        // The fixture ends the job; this run is still executing on its worker when the erasure starts.
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='RUNNING', processing_status='NONE', completed_at=NULL,"
                        + " started_at=CURRENT_TIMESTAMP, execution_started_at=CURRENT_TIMESTAMP,"
                        + " config_snapshot=CAST(? AS jsonb) WHERE id=?",
                mapper.writeValueAsString(snapshot.toJson(mapper)),
                jobId);
        UUID runId = agentJobRepository.findById(jobId).orElseThrow().getRunId();

        // Another workspace's financial row, which the erasure must leave exactly as it is.
        var otherWorkspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("running-usage-other")));
        long otherWorkspaceId = Objects.requireNonNull(otherWorkspace.getId());
        var otherWork = modelFixtures.work(otherWorkspace, "running-usage-other", "scm.pull_request", 77L);
        UUID otherJobId = otherWork.job().getId();
        UUID otherRun = Objects.requireNonNull(otherWork.job().getRunId());
        UUID otherCall = openCall(
                otherWorkspaceId,
                otherRun,
                UsageSourceType.REVIEW_JOB,
                otherJobId,
                otherWork.review().getId(),
                price);
        completeCall(otherWorkspaceId, otherCall, 77, 7);
        String otherRowQuery = "SELECT * FROM llm_usage_event WHERE workspace_id=? AND source_id=?";
        var otherRow = jdbc.queryForMap(otherRowQuery, otherWorkspaceId, otherJobId);

        // One call of the running attempt ended with reported usage, and one more is still at its provider.
        UUID ended = openCall(
                workspaceId,
                runId,
                UsageSourceType.REVIEW_JOB,
                jobId,
                work.review().getId(),
                price);
        completeCall(workspaceId, ended, 1000, 100);
        UUID stillOut = openCall(
                workspaceId,
                runId,
                UsageSourceType.REVIEW_JOB,
                jobId,
                work.review().getId(),
                price);

        long providerId = Objects.requireNonNull(provider.getId());
        var preview = personData.preview(administratorId, null, List.of(new PersonIdentity(providerId, "42", null)));
        UUID requestId = preview.request().getId();
        personData.requestErasure(requestId, administratorId, false, false);
        eraseAsPreviewed(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);

        // The cancellation settled the call still out; both rows keep their spend, not the job.
        String workspaceRows = "SELECT id, source_id, review_id, source_type, input_tokens, output_tokens,"
                + " total_calls, cost_usd, pricing_state, measurement_verification, funding_source FROM"
                + " llm_usage_event WHERE workspace_id=? ORDER BY input_tokens DESC";
        var settled = jdbc.queryForList(workspaceRows, workspaceId);
        assertThat(settled).hasSize(2);
        var measured = settled.getFirst();
        var unverifiable = settled.get(1);
        assertThat(measured.get("id")).isEqualTo(ended);
        assertThat(measured.get("source_id")).isNotNull().isNotEqualTo(jobId);
        assertThat(unverifiable.get("source_id"))
                .as("the calls of one attempt stay together")
                .isEqualTo(measured.get("source_id"));
        assertThat(measured.get("review_id")).isNull();
        assertThat(unverifiable.get("review_id")).isNull();
        assertThat(measured.get("source_type")).isEqualTo(UsageSourceType.REVIEW_JOB.name());
        assertThat(measured.get("input_tokens")).isEqualTo(1000L);
        assertThat(measured.get("output_tokens")).isEqualTo(100L);
        assertThat(measured.get("total_calls")).isEqualTo(1);
        assertThat(measured.get("cost_usd")).isEqualTo(new BigDecimal("0.001200"));
        assertThat(measured.get("pricing_state")).isEqualTo(UsagePricingState.PRICED.name());
        assertThat(measured.get("funding_source")).isEqualTo(UsageFundingSource.INSTANCE.name());
        assertThat(unverifiable.get("id")).isEqualTo(stillOut);
        assertThat(unverifiable.get("measurement_verification")).isEqualTo("UNVERIFIABLE");
        assertThat(unverifiable.get("pricing_state")).isEqualTo(UsagePricingState.UNPRICED.name());
        assertThat(unverifiable.get("cost_usd")).isNull();

        // The call still out returns only now: it measures its detached row and never names the job again.
        completeCall(workspaceId, stillOut, 500, 50);
        assertThat(jdbc.queryForMap(
                        "SELECT source_id, input_tokens, measurement_verification FROM llm_usage_event WHERE id=?",
                        stillOut))
                .containsEntry("source_id", measured.get("source_id"))
                .containsEntry("input_tokens", 500L)
                .containsEntry("measurement_verification", "VERIFIED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE source_id=? OR review_id=?",
                        Long.class,
                        jobId,
                        work.review().getId()))
                .isZero();
        assertThat(jdbc.queryForMap(otherRowQuery, otherWorkspaceId, otherJobId))
                .isEqualTo(otherRow);
    }

    @Test
    void shouldSuppressTheSelectedJobUntilItIsGoneWithItsTranscriptAndExportNoneOfThat() {
        eraseOnlyReviewsAnd();
        var provider = ownGitLab("composer-transcript");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "composer-transcript", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("composer-transcript")));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        var work = modelFixtures.work(workspace, "composer-transcript-" + workspaceId, "scm.pull_request", 42L);
        modelFixtures.result(work, Objects.requireNonNull(accountFor(target).getId()), "Composed result");
        UUID runId = Objects.requireNonNull(work.job().getRunId());
        var otherWorkspace = workspaces.saveAndFlush(
                WorkspaceTestFixtures.activeWorkspace(Unique.slug("composer-transcript-other")));
        long otherWorkspaceId = Objects.requireNonNull(otherWorkspace.getId());
        var otherWork = modelFixtures.work(otherWorkspace, "composer-transcript-other", "scm.pull_request", 77L);
        UUID otherRun = Objects.requireNonNull(otherWork.job().getRunId());
        transcriptPart(workspaceId, runId, "SERVED", "ANSWER-NAMES-THE-DEVELOPER-CANARY");
        transcriptPart(workspaceId, runId, "REPLY", null);
        transcriptPart(workspaceId, handedOffRun(work.job().getId(), runId), "REPLY", null);
        transcriptPart(otherWorkspaceId, otherRun, "SERVED", "OTHER-WORKSPACE-ANSWER");

        long providerId = Objects.requireNonNull(provider.getId());
        var preview = personData.preview(administratorId, null, List.of(new PersonIdentity(providerId, "42", null)));
        UUID requestId = preview.request().getId();
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        assertThat(counts.get("composer_transcript_part"))
                .as("the parts of the job's run and of the run that it handed off")
                .isEqualTo(3L);
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("composer_transcript_part")).isEmpty();
        assertThat(export.toString()).doesNotContain("ANSWER-NAMES-THE-DEVELOPER-CANARY");
        // A claim that still runs adds a part after the preview; the erasure deletes it too.
        transcriptPart(workspaceId, runId, "TEXT", null);

        UUID jobId = work.job().getId();
        personData.requestErasure(requestId, administratorId, false, false);
        assertThat(removals.held(Removals.Held.REVIEW_JOB, Set.of(jobId))).containsExactly(jobId);
        ErasureFixtures.run(personData, requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(removals.held(Removals.Held.REVIEW_JOB, Set.of(jobId))).isEmpty();
        assertThat(agentJobRepository.findById(jobId)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM composer_transcript_part WHERE workspace_id=?", Long.class, workspaceId))
                .isZero();
        assertThat(jdbc.queryForList(
                        "SELECT convert_from(answer, 'UTF8') FROM composer_transcript_part WHERE workspace_id=?",
                        String.class,
                        otherWorkspaceId))
                .as("another workspace's transcript stays")
                .containsExactly("OTHER-WORKSPACE-ANSWER");
    }

    /** The ended measuring run that a job keeps after its hand-off to the run {@code runId}. */
    private UUID handedOffRun(UUID jobId, UUID runId) {
        UUID measuring = UUID.randomUUID();
        // The database checks at the commit that the run and the job belong together.
        transactions.executeWithoutResult(status -> {
            assertThat(jdbc.update("""
                            INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                                available_at, stop_reason, created_at, started_at, ended_at)
                            SELECT ?, workspace_id, 'REVIEW', band, concurrency_key || ':measuring', 'ENDED', 0, 1,
                                available_at, 'HANDED_OFF', created_at, created_at, clock_timestamp()
                            FROM agent_run WHERE id = ?
                            """, measuring, runId)).isOne();
            assertThat(jdbc.update("UPDATE review_job SET handed_off_run_id = ? WHERE id = ?", measuring, jobId))
                    .isOne();
        });
        return measuring;
    }

    private void transcriptPart(long workspaceId, UUID runId, String kind, @Nullable String answer) {
        jdbc.update(
                "INSERT INTO composer_transcript_part (id, workspace_id, run_id, lease_epoch, kind, digest, answer)"
                        + " VALUES (gen_random_uuid(), ?, ?, 1, ?, ?, ?)",
                workspaceId,
                runId,
                kind,
                UUID.randomUUID().toString(),
                answer == null ? null : answer.getBytes(StandardCharsets.UTF_8));
    }

    /** Opens one call row under the run's current claim, as the proxy does before the call leaves. */
    private UUID openCall(
            long workspaceId,
            UUID runId,
            UsageSourceType sourceType,
            UUID sourceId,
            @Nullable UUID reviewId,
            LlmPriceSnapshot price) {
        int epoch = Objects.requireNonNull(
                jdbc.queryForObject("SELECT lease_epoch FROM agent_run WHERE id=?", Integer.class, runId));
        return Objects.requireNonNull(transactions.execute(tx -> usageRecorder.open(new LlmUsageRecorder.OpenCall(
                workspaceId,
                runId,
                Math.max(1, epoch),
                sourceType == UsageSourceType.CONVERSATION_TURN ? "CONVERSATION_TURN" : "PRACTICE_REVIEW",
                sourceType,
                sourceId,
                Math.max(0, sourceType == UsageSourceType.CONVERSATION_TURN ? epoch : epoch - 1),
                reviewId,
                ModelKind.CHAT,
                null,
                "gpt-5",
                price,
                null))));
    }

    private void completeCall(long workspaceId, UUID call, long input, long output) {
        transactions.executeWithoutResult(tx ->
                usageRecorder.complete(call, workspaceId, new LlmUsageRecorder.CallUsage(input, output, 0, 0, 0, 0)));
    }

    private ExternalInspectionFixture externalInspectionFixture() {
        return externalInspectionFixture(FeedbackCopyState.WRITE_STARTED);
    }

    /** The fixture's copy before its send: nothing is outside Hephaestus. */
    private ExternalInspectionFixture plannedCopyFixture() {
        return externalInspectionFixture(FeedbackCopyState.PLANNED);
    }

    private ExternalInspectionFixture externalInspectionFixture(FeedbackCopyState state) {
        var provider = ownGitLab("privacy-gitlab");
        String reviewedWorkUrl = provider.getServerUrl() + "/team/repo/-/merge_requests/19";
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "display-only", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("external-inspection")));
        var work = modelFixtures.work(workspace, "external-inspection-" + workspace.getId(), "scm.pull_request", 42L);
        var result = modelFixtures.result(
                work, Objects.requireNonNull(accountFor(target).getId()), "Inspection result");
        var feedback =
                modelFixtures.feedback(result, FeedbackDestination.ON_WORK, FeedbackState.READY, "Prepared feedback");
        jdbc.update("""
            INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,subject_account_id,
              max_attempts,next_attempt_at,created_at,updated_at, wanted, seen)
            SELECT uuidv7(),f.workspace_id,'DELIVER_FEEDBACK','feedback:' || f.id,'feedback:' || f.id || ':1:POST',
              'v0:' || gen_random_uuid(), 'ADMITTED',jsonb_build_object('feedbackId',f.id),f.person_account_id,8,CURRENT_TIMESTAMP + INTERVAL '1 day',
              CURRENT_TIMESTAMP,CURRENT_TIMESTAMP, 'PRESENT', 'NOTHING'
              FROM feedback f WHERE f.workspace_id=? AND f.id=?
            """, workspace.getId(), feedback.getId());
        var copyId = FeedbackIds.copy(feedback.getId(), FeedbackCopyKind.SUMMARY, 0);
        jdbc.update(
                """
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,body,write_key,write_marker,write_started_at,external_url,created_at)
                VALUES (?,?,?,'SUMMARY',0,?,NULL,?,?,CASE WHEN ? THEN CURRENT_TIMESTAMP END,?,CURRENT_TIMESTAMP)
                """,
                copyId,
                workspace.getId(),
                feedback.getId(),
                state.name(),
                copyId.toString(),
                FeedbackTestMarkers.copyMarker(copyId),
                state == FeedbackCopyState.WRITE_STARTED,
                state == FeedbackCopyState.WRITE_STARTED ? reviewedWorkUrl : null);
        return new ExternalInspectionFixture(
                Objects.requireNonNull(administrator.getId()),
                Objects.requireNonNull(provider.getId()),
                Objects.requireNonNull(workspace.getId()),
                feedback.getId(),
                reviewedWorkUrl);
    }

    private record ExternalInspectionFixture(
            long administratorId, long providerId, long workspaceId, UUID feedbackId, String reviewedWorkUrl) {}

    @Test
    void shouldRequireExactProviderKeysInsteadOfUsingSlackActorCaches() {
        IdentityProvider scm = ownGitLab("cache-gitlab");
        IdentityProvider slack =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
        User target = users.saveAndFlush(TestUserFactory.createUser(42L, "cached-person", scm));
        Workspace workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("cached-person")));
        membership(workspace, target);
        String team = "T" + Unique.id();
        String slackUser = "U" + Unique.id();
        message(workspace, team, "100.1", "100.1", slackUser, target, "Captured contribution");
        PersonIdentity gitlabKey = new PersonIdentity(Objects.requireNonNull(scm.getId()), "42", null);
        PersonIdentity slackKey = new PersonIdentity(Objects.requireNonNull(slack.getId()), slackUser, team);
        var scmScope = resolver.resolve(null, List.of(gitlabKey));
        assertThat(scmScope.userIds()).containsExactly(target.getId());
        assertThat(scmScope.identities()).doesNotContain(slackKey);
        var slackScope = resolver.resolve(null, List.of(slackKey));
        assertThat(slackScope.userIds()).isEmpty();
        assertThat(slackScope.identities()).doesNotContain(gitlabKey);
        assertThat(resolver.resolve(null, List.of(gitlabKey, slackKey)).userIds())
                .containsExactly(target.getId());
    }

    @Test
    void shouldRejectErasureAuthorizedByAnAdministratorWhoseRoleWasRevokedAfterPreview() {
        eraseOnlyTheAccountAndItsNamespaces();
        IdentityProvider scm = ownGitLab("role-gitlab");
        User target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", scm));
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var preview = personData.preview(
                administratorId, null, List.of(new PersonIdentity(Objects.requireNonNull(scm.getId()), "42", null)));
        administrator.setAppRole(Account.AppRole.USER);
        accounts.saveAndFlush(administrator);
        assertThatThrownBy(() -> personData.requestErasure(preview.request().getId(), administratorId, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(removals.isRemoved(
                        target.getProviderId(), target.getNativeId().toString(), null))
                .isFalse();
        assertThat(users.findById(target.getId()).orElseThrow().getLogin()).isEqualTo("target");
    }

    @Test
    void shouldPreserveActualAdministratorWhenAnotherAdministratorUsesThePersonsOwnPreview() {
        eraseOnlyTheAccountAndItsNamespaces();
        Account person = new Account("Person");
        person.setAppRole(Account.AppRole.APP_ADMIN);
        person = accounts.saveAndFlush(person);
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long personId = Objects.requireNonNull(person.getId());
        long administratorId = Objects.requireNonNull(administrator.getId());
        var preview = personData.preview(personId, personId, List.of());
        UUID requestId = preview.request().getId();
        assertThatThrownBy(() -> personData.requestErasure(requestId, personId, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Another instance admin");
        personData.requestErasure(requestId, administratorId, true, false);
        eraseAsPreviewed(requestId);
        var receipt = personData.get(requestId).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipt.getAdministratorAccountId()).isEqualTo(administratorId);
        assertThat(accounts.findById(administratorId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    /** The person has no account, so only the copies name them. {@link EveryStoreErasureIntegrationTest} has an account. */
    @Test
    void shouldEraseAffectedProofAndPreserveUnrelatedWorkWhenThePersonAppearsInCopiedEvidence() {
        eraseOnlyReviewsAnd(
                ConversationEntryRepository.COPIES_PERSON_DATA_STORE,
                "conversation_entry_feedback_copy",
                "conversation_entry",
                "conversation_turn",
                "conversation");
        var provider = ownGitLab("secondary-evidence");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "OTHER-PROFILE-CANARY", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        List<DerivedConversation> affected = new ArrayList<>();
        List<UUID> copiedJobs = new ArrayList<>();
        for (int index = 0; index < 2; index++) {
            var workspace =
                    workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("secondary-" + index)));
            var derived = seedDerivedConversation(workspace, 1000L + index, other);
            affected.add(derived);
            copiedJobs.add(derived.jobId());
            var copiedResult = practiceResultRepository
                    .findById(derived.practiceResultIds().getFirst())
                    .orElseThrow();
            modelFixtures.copied(copiedResult, new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "42", null));
            resultMarks.saveAndFlush(ResultMark.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(copiedResult.getWorkspaceId())
                    .resultId(copiedResult.getId())
                    .createdById(administratorId)
                    .reason("OTHER-REVIEW-MARK-CANARY")
                    .createdAt(Instant.now())
                    .build());
            keepCompositionInputs(derived);
            keepWorkPlaceHandoff(derived);
            // A removed folder must not hide the job that copied this person's data.
            jdbc.update(
                    """
                    INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                    VALUES (?,?,?,'ERASED',CAST(? AS jsonb))
                    """,
                    UUID.randomUUID(),
                    workspace.getId(),
                    derived.jobId(),
                    mapper.writeValueAsString(Map.of(
                            "identities",
                            List.of(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "42", null)),
                            "repositories",
                            List.of())));
        }
        var unrelatedWorkspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("secondary-keep")));
        var unrelated = seedDerivedConversation(unrelatedWorkspace, 2000L, other);
        keepCompositionInputs(unrelated);
        keepWorkPlaceHandoff(unrelated);
        var preview = personData.preview(
                administratorId,
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
        UUID requestId = preview.request().getId();
        var scope = mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        assertThat(scope.derivedJobIds()).containsExactlyInAnyOrderElementsOf(copiedJobs);
        assertThat(scope.names())
                .as("the request keeps the names, because the restriction removes the profile")
                .contains("target");
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.toString())
                .doesNotContain(
                        "Result title",
                        "Practice guidance for developer",
                        "Delivered guidance",
                        "OTHER-REVIEW-MARK-CANARY");
        assertThat(export.path("stores").path("result"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(affected.stream()
                        .map(derived -> derived.practiceResultIds().getFirst().toString())
                        .toList());
        assertThat(export.path("stores").path("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(affected.stream()
                        .map(derived -> derived.preparedId().toString())
                        .toList());
        assertThat(export.path("stores").path("result_mark")).hasSize(2);
        assertThat(export.path("stores").path("person_evidence_copy"))
                .extracting(row -> row.path("jobId").asString())
                .containsExactlyInAnyOrderElementsOf(
                        copiedJobs.stream().map(UUID::toString).toList());
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        assertThat(counts.get("person_evidence_copy")).isEqualTo(2L);
        assertThat(counts.get("review_composition_basis")).isEqualTo(2L);
        assertThat(counts.get("work_place_handoff")).isEqualTo(2L);
        assertThat(counts.get("result")).isEqualTo(2L);
        assertThat(counts.get("feedback")).isEqualTo(2L);
        assertThat(export.path("stores").path("review_composition_basis").toString())
                .doesNotContain("ORIGINAL-BASIS-CANARY", "BASIS-COPIES-CANARY", "BASIS-TOOLS-CANARY");
        assertThat(export.path("stores").path("work_place_handoff")).hasSize(2);
        assertThat(export.path("stores").path("work_place_handoff").toString())
                .doesNotContain("WORK-PLACE-HANDOFF-CANARY");
        assertThat(export.path("stores").path("review_job"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(
                        copiedJobs.stream().map(UUID::toString).toList());
        assertThat(export.path("stores").path("review_job"))
                .allSatisfy(row -> assertThat(row.has("capture")).isFalse());
        assertThat(export.path("stores").path(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isEmpty();
        assertThat(export.toString())
                .doesNotContain(
                        "OTHER-PROFILE-CANARY",
                        "credential-canary",
                        "Practice guidance for developer",
                        "context/conversation.json");
        // The frozen selection names workspaces, so a tool result written after the preview is redacted too.
        Workspace firstAffected =
                workspaces.findById(affected.getFirst().workspaceId()).orElseThrow();
        UUID laterToolResult = seedToolResult(firstAffected, other);
        // The context folder's tools copy data as fetch_context did.
        List<UUID> folderResults = List.of(
                seedToolResult(firstAffected, other, "read"),
                seedToolResult(firstAffected, other, "bash"),
                seedToolResult(firstAffected, other, "load_context"));
        UUID linkedAnswer =
                seedFeedbackAnswer(firstAffected, other, affected.getFirst().deliveredId());
        personData.requestErasure(requestId, administratorId, true, false);
        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        for (var derived : affected) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM review_composition_basis WHERE job_id=?",
                            Integer.class,
                            derived.jobId()))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM work_place_handoff WHERE job_id=?", Integer.class, derived.jobId()))
                    .isZero();
            assertThat(practiceResultRepository.findById(
                            derived.practiceResultIds().getFirst()))
                    .isEmpty();
            assertThat(practiceResultRepository.findById(
                            derived.practiceResultIds().getLast()))
                    .isPresent();
            assertThat(feedbackRepository.findById(derived.preparedId())).isEmpty();
            assertThat(feedbackRepository.findById(derived.deliveredId())).isPresent();
            var answer =
                    conversationEntryRepository.findById(derived.messageId()).orElseThrow();
            assertThat(answer.isRedacted()).isTrue();
            assertThat(answer.getText()).isEmpty();
            assertThat(agentJobRepository.findById(derived.jobId())).isEmpty();
            assertThat(conversationEntryRepository
                            .findById(derived.toolResultId())
                            .orElseThrow()
                            .isRedacted())
                    .isTrue();
        }
        assertThat(conversationEntryRepository
                        .findById(laterToolResult)
                        .orElseThrow()
                        .isRedacted())
                .isTrue();
        assertThat(folderResults)
                .allSatisfy(result -> assertThat(conversationEntryRepository
                                .findById(result)
                                .orElseThrow()
                                .isRedacted())
                        .as("a context folder result is erased with the person")
                        .isTrue());
        // A safe tool result stays; its answer could still have used the earlier copied context.
        var answer = conversationEntryRepository.findById(linkedAnswer).orElseThrow();
        assertThat(answer.isRedacted()).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM conversation_entry WHERE workspace_id=? AND turn_id=? AND kind='TOOL_RESULT'"
                                + " AND payload->'message'->>'toolName'='show_feedback' AND redacted_at IS NULL",
                        UUID.class,
                        firstAffected.getId(),
                        answer.getTurnId()))
                .hasSize(1);
        for (var derived : affected) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM person_evidence_copy WHERE workspace_id=? AND payload<>'{}'::jsonb",
                            Long.class,
                            derived.workspaceId()))
                    .isZero();
        }
        assertThat(agentJobRepository.findById(unrelated.jobId()).orElseThrow().getCapture())
                .isNotNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_composition_basis WHERE job_id=?",
                        Integer.class,
                        unrelated.jobId()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM work_place_handoff WHERE job_id=?", Integer.class, unrelated.jobId()))
                .isEqualTo(1);
        assertThat(conversationEntryRepository
                        .findById(unrelated.toolResultId())
                        .orElseThrow()
                        .isRedacted())
                .isFalse();
        assertThat(users.findById(other.getId()).orElseThrow().getLogin()).isEqualTo("OTHER-PROFILE-CANARY");
        assertThat(removals.isRemoved(
                        target.getProviderId(), target.getNativeId().toString(), null))
                .isTrue();
        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldDetachTheCallsOfATurnThatOpenedAfterThePreviewWhenTheErasureRuns() {
        eraseOnly(
                "user",
                "identity",
                "membership",
                "account",
                "conversation_entry",
                "conversation_turn",
                "conversation",
                "llm_usage_event");
        var provider = ownGitLab("usage-erasure");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "ask-usage-erasure", provider));
        long accountId = Objects.requireNonNull(accountFor(target).getId());
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("ask-usage-erasure")));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        membership(workspace, target);
        var conversation = conversations.findOrCreateMain(workspaceId, accountId);
        var asked = conversationTurns.submit(
                workspaceId,
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "How did my review go?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        ConversationTurn turn = claims.claim(asked.turn());
        var llm = LlmCatalogTestFixtures.admittedConversationConfig();
        var price = LlmPriceJson.read(llm.price()).orElseThrow();
        var admitted = ConversationTurnStarter.admission(llm);

        // The preview freezes the claimed turn before any call of it has a row.
        long providerId = Objects.requireNonNull(provider.getId());
        var preview = personData.preview(administratorId, null, List.of(new PersonIdentity(providerId, "42", null)));
        UUID requestId = preview.request().getId();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE source_id=?", Long.class, turn.getId()))
                .isZero();

        // The admission commits before the erasure suppresses the account; one call ends and one is still out.
        transactions.executeWithoutResult(tx -> conversationTurns.admit(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                admitted.toJson()));
        UUID ended =
                openCall(workspaceId, turn.getRunId(), UsageSourceType.CONVERSATION_TURN, turn.getId(), null, price);
        completeCall(workspaceId, ended, 100_000, 0);
        UUID stillOut =
                openCall(workspaceId, turn.getRunId(), UsageSourceType.CONVERSATION_TURN, turn.getId(), null, price);

        personData.requestErasure(requestId, administratorId, false, false);
        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);

        // The turn's deletion settled the call still out; both rows keep their spend, detached together.
        String financial = "SELECT id, source_id, review_id, run_id, input_tokens, cost_usd, measurement_verification"
                + " FROM llm_usage_event WHERE workspace_id=? AND source_type='CONVERSATION_TURN' ORDER BY input_tokens"
                + " DESC";
        var kept = jdbc.queryForList(financial, workspaceId);
        assertThat(kept).hasSize(2);
        assertThat(kept.getFirst().get("id")).isEqualTo(ended);
        assertThat(kept.getFirst().get("source_id")).isNotNull().isNotEqualTo(turn.getId());
        assertThat(kept.get(1).get("source_id")).isEqualTo(kept.getFirst().get("source_id"));
        assertThat(kept.getFirst().get("review_id")).isNull();
        assertThat(kept.getFirst().get("run_id"))
                .as("a deleted turn's run is gone")
                .isNull();
        assertThat(kept.getFirst().get("input_tokens")).isEqualTo(100_000L);
        assertThat((BigDecimal) kept.getFirst().get("cost_usd")).isEqualByComparingTo("1.00");
        assertThat(kept.get(1).get("id")).isEqualTo(stillOut);
        assertThat(kept.get(1).get("measurement_verification")).isEqualTo("UNVERIFIABLE");

        // The call still out returns after the erasure; it measures its detached row and names no turn.
        completeCall(workspaceId, stillOut, 50_000, 0);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE source_id=?", Long.class, turn.getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT input_tokens FROM llm_usage_event WHERE id=?", Long.class, stillOut))
                .isEqualTo(50_000L);
    }

    /**
     * A Hephaestus message in the owner's conversation that showed prepared feedback, with its successful
     * {@code show_feedback} result, which copies no one's data.
     */
    private UUID seedFeedbackAnswer(Workspace workspace, User owner, UUID feedbackId) {
        Conversation conversation = conversationOf(workspace, owner);
        UUID turnId = conversationTurns
                .submit(
                        workspace.getId(),
                        conversation.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                "What did my review say?",
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn()
                .getId();
        ConversationEntry answer = conversationEntries.append(
                workspace.getId(),
                conversation.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.ANSWER,
                        ConversationEntry.Surface.APP,
                        "",
                        ConversationLedgerFixtures.toolCall(
                                ConversationLedgerFixtures.piId(),
                                "show-call",
                                "show_feedback",
                                mapper.createObjectNode()
                                        .put("feedbackId", feedbackId.toString())
                                        .put("text", "Shown guidance")),
                        turnId,
                        null,
                        null));
        conversationEntries.append(
                workspace.getId(),
                conversation.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.TOOL_RESULT,
                        ConversationEntry.Surface.APP,
                        "",
                        ConversationLedgerFixtures.toolResult(
                                ConversationLedgerFixtures.piId(),
                                "show-call",
                                "show_feedback",
                                "Shown to the developer: feedback " + feedbackId,
                                false),
                        turnId,
                        null,
                        null));
        return answer.getId();
    }
}
