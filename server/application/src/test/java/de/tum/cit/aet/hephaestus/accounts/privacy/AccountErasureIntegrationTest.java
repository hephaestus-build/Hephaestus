package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateNonceStore;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyMentorHistory;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.ScmRestrictedIdentitySweep;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceReservation;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class AccountErasureIntegrationTest extends BaseIntegrationTest implements EmptyMentorHistory {
    @Autowired
    private ExportRunner exportRunner;

    private static final String ADMIN_BROWSER = "admin-browser-agent";

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private WorkspaceNamespaceReservation namespaceReservations;

    @Autowired
    private WorkspaceSlugService workspaceSlugs;

    @TempDir
    private Path evidenceRoot;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private RecordedScmWork recordedWork;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private ObjectProvider<ReviewJobLifecycleService> lifecycles;

    @Autowired
    private ProviderEventStore providerEvents;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ExportGenerationWorker exportWorker;

    @Autowired
    private AccountExportRepository accountExports;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private Removals removals;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private ConversationAdmission conversation;

    @Autowired
    private ResultMarkRepository resultMarks;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OAuthStateNonceStore oauthNonces;

    @Autowired
    private IssuedJwtRepository issuedTokens;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private UserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private GitHubInstallationBinding installationBinding;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SlackMessageRepository slackMessages;

    @Autowired
    private SlackThreadRepository slackThreads;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTimeline conversationTimeline;

    @Autowired
    private ConversationEntryService conversationEntries;

    @Autowired
    private ConversationEntryRepository conversationEntryRepository;

    @Autowired
    private ConversationTurnService conversationTurns;

    @Autowired
    private ReviewJobRepository agentJobRepository;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackCopyRepository feedbackCopyRepository;

    @Autowired
    private LlmUsageRecorder usageRecorder;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AttemptInputs attemptInputs;

    /** The stores that the personal-data map keeps rows in after an erasure. */
    static final Set<String> RETAINED_AFTER_ERASURE = Set.of(
            "account",
            "user",
            "identity_restriction",
            "privacy_journal",
            "slack_thread",
            // The frozen selection names workspaces, not entries.
            ConversationEntryRepository.COPIES_PERSON_DATA_STORE);

    private @Nullable PersonErasureAllStoresFixture allStoresFixture;

    @BeforeEach
    void clearRows() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void removeTheInstanceRowsThatTheFixtureCreated() {
        if (allStoresFixture != null) allStoresFixture.removeInsertedSingletons();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldEraseDeliveriesThatArriveBetweenPreviewAdmissionAndExecution(IntegrationKind kind) {
        eraseArrivals(kind, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "SLACK", "OUTLINE"})
    void shouldEraseDeliveriesThatArriveBeforeAFailedRequestIsResumed(IntegrationKind kind) {
        eraseArrivals(kind, true);
    }

    @Test
    void shouldDetachPersonalCallsBeforeDeletingTheirRunsAndTheAccount() {
        assertThat(registry.stores())
                .extracting(PersonDataRegistry.Store::store)
                .containsSubsequence("llm_usage_event", "agent_run", "account");
    }

    /**
     * Each erasure step commits on its own. A withdrawal hides its feedback's text, also from a new account export, so
     * the step that deletes a withdrawal never commits before the one that deletes its feedback.
     */
    @Test
    void shouldEraseFeedbackDecisionsNoEarlierThanTheirFeedback() {
        var order =
                registry.stores().stream().map(PersonDataRegistry.Store::store).toList();
        assertThat(order.indexOf("feedback")).isNotNegative();
        assertThat(order.indexOf("feedback_decision")).isGreaterThan(order.indexOf("feedback"));
    }

    @Test
    void shouldKeepWithdrawnWordsOutOfFreshExportsBetweenCommittedErasureSteps() {
        var admin = new Account("Erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long developer = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Feedback recipient")).getId());
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://withdrawal-erasure.example.test"));
        users.saveAndFlush(TestUserFactory.createUser(42L, "erasure-subject", provider));
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("withdrawal-erasure"));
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
        var stores =
                registry.stores().stream().map(PersonDataRegistry.Store::store).toList();
        String previousStore = stores.get(stores.indexOf("feedback") - 1);
        var paused = pauseAfterStore(requestId, previousStore);
        assertThat(PersonDataReceiptCounts.of(mapper, paused.getCompletedJson()))
                .doesNotContainKey("feedback");
        assertThat(freshAccountExport(developer))
                .contains(keptWords, withdrawn.getId().toString())
                .doesNotContain(withdrawnWords);

        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(feedbackRepository.findByIdAndWorkspaceId(withdrawn.getId(), withdrawn.getWorkspaceId()))
                .isEmpty();
        assertThat(freshAccountExport(developer))
                .contains(keptWords)
                .doesNotContain(withdrawnWords, withdrawn.getId().toString());
    }

    private PersonDataRequest pauseAfterStore(UUID requestId, String store) {
        var shipping = mock(PrivacyJournalShipping.class);
        when(shipping.erasurePending(requestId))
                .thenAnswer(ignored -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT jsonb_exists(completed_json::jsonb, ?) FROM person_data_request WHERE id=?",
                        Boolean.class,
                        store,
                        requestId)));
        erasure(shipping, beans.getBean(AccountDeletion.class)).run(requestId);

        var paused = personData.get(requestId).request();
        assertThat(paused.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(PersonDataReceiptCounts.of(mapper, paused.getCompletedJson()))
                .containsKey(store);
        return paused;
    }

    @Test
    void shouldFinishAnApprovedErasureWhenTheAdministratorLosesTheRoleBetweenPasses() {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person")).getId());
        var id = personData.preview(adminId, personId, List.of()).request().getId();
        personData.requestErasure(id, adminId, false, false);
        pauseAfterStore(id, registry.stores().getFirst().store());

        assertThat(jdbc.update("UPDATE account SET app_role='USER' WHERE id=?", adminId))
                .isOne();
        personData.run(id);

        var completed = personData.get(id).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getAdministratorAccountId()).isEqualTo(adminId);
        assertThat(accounts.findById(personId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
    }

    @Test
    void shouldFinishErasingProviderIdentitiesWhenTheAdministratorIsErasedBetweenPasses() {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://erasure.example.test"));
        users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null);
        var id = personData.preview(adminId, null, List.of(identity)).request().getId();
        personData.requestErasure(id, adminId, false, false);
        var paused = pauseAfterStore(id, registry.stores().getFirst().store());
        assertThat(personData.scope(paused).accountId()).isNull();

        personData.eraseForAccount(adminId);
        assertThat(personData.get(id).request().getAdministratorAccountId()).isNull();
        personData.run(id);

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

        erasure(beans.getBean(PrivacyJournalShipping.class), recording).eraseForAccount(accountId);

        assertThat(marks).containsExactly("startErasureOnce " + accountId);
        var tombstone = accounts.findById(accountId).orElseThrow();
        assertThat(tombstone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getDeletedAt())
                .as("the mark set the deletion time")
                .isNotNull();
    }

    private PersonDataService erasure(PrivacyJournalShipping shipping, AccountDeletion accountDeletion) {
        var service = new PersonDataService(
                beans.getBean(PersonDataScopeResolver.class),
                registry,
                beans.getBean(PersonDataRequestRepository.class),
                beans.getBean(PersonDataErasureHold.class),
                accountDeletion,
                beans.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                beans.getBean(MeterRegistry.class),
                journal,
                shipping,
                replyDeletions);
        return PersonDataService.class.cast(
                beans.getAutowireCapableBeanFactory().initializeBean(service, "personDataWithPausedJournal"));
    }

    /** Reads person data as the person-data job does: in a transaction bound to the person's account. */
    private <T> T asJob(long account, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(account);
            return read.get();
        }));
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
        var administrator = new Account("OIDC erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        // An issuer can have a path, and its subject is an opaque string that two issuers can both use.
        String subject = "ada";
        var school = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OIDC, "https://login.erasure.example.test/realms/school"));
        var other = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OIDC, "https://login.erasure.example.test/realms/other"));
        long erased = linkedAccount("OIDC person", school, subject);
        long kept = linkedAccount("Same subject at another issuer", other, subject);

        assertThat(freshAccountExport(erased)).contains("OIDC");

        var preview = personData.preview(administratorId, erased, List.of());
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        personData.run(preview.request().getId());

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
    }

    @Test
    void shouldEraseOnlyTheRequestedFigmaIdentity() {
        var admin = new Account("Erasure administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.FIGMA, "https://figma.erasure.example"));
        long erased = linkedAccount("Member", provider, "figma-42");
        long kept = linkedAccount("Other member", provider, "figma-43");
        var request = personData.preview(operator, erased, List.of()).request().getId();
        personData.requestErasure(request, operator, true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(links.findByAccount_Id(erased)).isEmpty();
        assertThat(removals.isRemoved(Objects.requireNonNull(provider.getId()), "figma-42", null))
                .isTrue();
        assertThat(links.findByAccount_Id(kept))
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseOnlyTheFrozenSlackTeamWhenAnOldSelectionContinuesOrResumes(boolean resume) {
        var admin = new Account("Slack erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var slack = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        var identity = new PersonIdentity(Objects.requireNonNull(slack.getId()), "U1", "TA");
        long workspace = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-choices"))
                .getId();
        var ended = new Connection(workspace, IntegrationKind.SLACK, new SlackConfig("TA", null, null));
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        var current = new Connection(workspace, IntegrationKind.SLACK, new SlackConfig("TB", null, null));
        ConnectionFixtures.reachState(current, ConnectionState.ACTIVE);
        connections.saveAndFlush(current);
        jdbc.update("""
                INSERT INTO slack_participant_consent(workspace_id,slack_team_id,slack_user_id,ingestion_opted_out,decided_at)
                VALUES (?,'TA','U1',true,'2026-01-01T00:00:00Z'), (?,'TB','U1',true,'2026-02-01T00:00:00Z')
                """, workspace, workspace);

        var request = personData.preview(operator, null, List.of(identity)).request();
        var id = request.getId();
        String store = "slack_participant_consent";
        var old = mapper.readValue("""
                {"rows":[{"columns":{"workspace_id":"%d","slack_user_id":"U1"}}]}
                """.formatted(workspace), PersonDataSelection.class);
        var consent = TestDataOwner.contributors(catalogs).stream()
                .filter(contributor -> contributor.store().equals(store))
                .findFirst()
                .orElseThrow();
        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        var other = new PersonScope(null, List.of(new PersonIdentity(identity.providerId(), "U1", "TB")), List.of());
        var otherKeys = consent.select(other);
        assertThat(otherKeys.rows()).hasSize(1);
        assertThat(PersonDataBundles.records(consent, otherKeys, scope)).isEmpty();
        assertThat(PersonDataBundles.records(consent, old, scope))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("slack_team_id").asString()).isEqualTo("TA");
                    assertThat(row.path("ingestion_opted_out").asBoolean()).isTrue();
                    assertThat(Instant.parse(row.path("decided_at").asString()))
                            .isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
                });

        personData.requestErasure(id, operator, true, false);
        var paused = pauseAfterStore(id, "slack_channel_consent_event");
        var frozen = mapper.readValue(Objects.requireNonNull(paused.getSelectionsJson()), ObjectNode.class);
        frozen.set(store, mapper.valueToTree(old));
        jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", frozen.toString(), id);
        if (resume) {
            jdbc.update("""
                    UPDATE person_data_request SET state='FAILED', failure_code='STORE_ERASURE_FAILED' WHERE id=?
                    """, id);
            personData.requestErasure(id, operator, true, false);
        }

        // Check the step before the final sweep can find a missed row and repair it.
        var erased = pauseAfterStore(id, store);
        assertThat(PersonDataReceiptCounts.of(mapper, erased.getCompletedJson()))
                .containsEntry(store, 1L);
        personData.run(id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForMap("""
                SELECT slack_team_id, ingestion_opted_out FROM slack_participant_consent
                WHERE workspace_id=? AND slack_user_id='U1'
                """, workspace))
                .containsEntry("slack_team_id", "TB")
                .containsEntry("ingestion_opted_out", true);
        assertThat(PersonDataBundles.records(consent, old, scope)).isEmpty();
    }

    @Test
    void shouldContinueAnErasureBetweenSlackMessagesAndThePersonalGrant() {
        var admin = new Account("Slack erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Slack member")).getId());
        long workspace = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-erasure"))
                .getId();
        long connection = Objects.requireNonNull(connections
                .saveAndFlush(new Connection(workspace, IntegrationKind.SLACK, new SlackConfig("T1", null, null)))
                .getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                workspace,
                person);
        long message = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO slack_message (workspace_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                VALUES (?,'T1','C1','1795680000.000001',?,'Own message') RETURNING id
                """, Long.class, workspace, person));
        long grant = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO slack_personal_context_grant
                    (workspace_id,account_id,connection_id,team_id,slack_user_id,generation,terms_version,granted_at)
                VALUES (?,?,?,'T1','UTARGET',1,1,now()) RETURNING id
                """, Long.class, workspace, person, connection));

        var id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);
        var paused = pauseAfterStore(id, "slack_message");
        var done = PersonDataStoreReceipt.read(mapper, paused.getCompletedJson());
        assertThat(done).doesNotContainKeys("slack_thread", "slack_personal_context_grant");
        var receipt = Objects.requireNonNull(done.get("slack_message"));
        assertThat(receipt.count()).isOne();

        // The previous catalog wrote these keys. Its message step committed, and the grant is still pending.
        var frozen = mapper.readValue(Objects.requireNonNull(paused.getSelectionsJson()), ObjectNode.class);
        var oldKeys = mapper.readTree("""
                {
                    "slack_message":{"rows":[{"columns":{"id":"%d"}}]},
                    "slack_thread":{"rows":[]},
                    "slack_personal_context_grant":{"rows":[{"columns":{"id":"%d"}}]},
                    "slack_participant_consent":{"rows":[]},
                    "slack_channel_consent_event":{"rows":[]},
                    "slack_monitored_channel":{"rows":[]}
                }
                """.formatted(message, grant));
        for (var name : oldKeys.propertyNames()) {
            assertThat(frozen.path(name).path("rows"))
                    .as(name)
                    .isEqualTo(oldKeys.path(name).path("rows"));
            frozen.set(name, oldKeys.path(name));
        }
        jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", frozen.toString(), id);

        personData.run(id);
        var request = personData.get(id).request();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var receipts = PersonDataStoreReceipt.read(mapper, request.getCompletedJson());
        assertThat(receipts).containsEntry("slack_message", receipt);
        assertThat(receipts)
                .containsKeys(
                        "slack_thread",
                        "slack_participant_consent",
                        "slack_channel_consent_event",
                        "slack_monitored_channel");
        assertThat(Objects.requireNonNull(receipts.get("slack_personal_context_grant"))
                        .count())
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM slack_personal_context_grant WHERE id=?", Long.class, grant))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM slack_message WHERE id=?", Long.class, message))
                .isZero();
    }

    @Test
    void shouldCompleteAnErasureAdmittedBeforeALiveStoreWasAdded() {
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
        oldSelection.remove("result_mark");
        jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", oldSelection.toString(), id);

        personData.run(id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldKeepTheErasurePreviewValidAfterReplayRetentionDeletesTheRow() {
        Account administrator = new Account("Replay erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person with a replay")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("replayed-retention"));
        String delivery = inboxArrival(workspace.getId(), IntegrationKind.GITHUB, "https://github.com", "owner", "{}");
        jdbc.update(
                "UPDATE provider_event SET replayed_by=?,state='DONE',ended_at=clock_timestamp()-interval '4 days'"
                        + " WHERE delivery_key=?",
                person,
                delivery);
        var preview = personData.preview(administratorId, person, List.of());
        providerEvents.deleteEnded(
                Instant.now().minus(3, ChronoUnit.DAYS), Instant.now().minus(30, ChronoUnit.DAYS));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, delivery))
                .isZero();
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        personData.run(preview.request().getId());
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void eraseArrivals(IntegrationKind kind, boolean resume) {
        var administrator = new Account("Inbox erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        String origin = IntegrationKind.SLACK.equals(kind) ? "https://slack.com" : "https://inbox-erasure.example.test";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.valueOf(kind.name()), origin));
        var first = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("inbox-erasure-first"));
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("inbox-erasure-second"));
        String subject = IntegrationKind.GITHUB.equals(kind) || IntegrationKind.GITLAB.equals(kind) ? "42" : "U42";
        String body = mapper.writeValueAsString(
                switch (kind.name()) {
                    case "GITHUB" -> Map.of("sender", Map.of("id", 42, "login", "person"), "text", "private");
                    case "GITLAB" ->
                        Map.of("user_id", 42, "object_attributes", Map.of("author_id", 42), "text", "private");
                    default -> Map.of("user", "U42", "text", "private");
                });
        String frozen = inboxArrival(first.getId(), kind, origin, "T1", body);
        String foreign = inboxArrival(second.getId(), kind, "https://another-source.example.test", "T1", body);
        String anotherTeam =
                inboxArrival(second.getId(), kind, origin, "T2", IntegrationKind.SLACK.equals(kind) ? body : "{}");
        var preview = personData.preview(
                administratorId,
                null,
                List.of(new PersonIdentity(
                        Objects.requireNonNull(provider.getId()),
                        subject,
                        IntegrationKind.SLACK.equals(kind) ? "T1" : null)));
        UUID request = preview.request().getId();
        String beforeAdmission = inboxArrival(second.getId(), kind, origin, "T1", body);
        personData.requestErasure(request, administratorId, true, false);
        String afterAdmission = inboxArrival(first.getId(), kind, origin, "T1", body);
        List<String> erasedDeliveries = new ArrayList<>(List.of(frozen, beforeAdmission, afterAdmission));
        if (resume) {
            // The inbox step committed, then a later store failed. Recovery must run the live predicate again.
            jdbc.update(
                    "DELETE FROM provider_event WHERE delivery_key IN (?,?,?)",
                    frozen,
                    beforeAdmission,
                    afterAdmission);
            String completed = mapper.writeValueAsString(
                    Map.of("provider_event", new PersonDataStoreReceipt(3, Instant.now(), administratorId)));
            jdbc.update(
                    "UPDATE person_data_request SET"
                            + " state='FAILED',failure_code='STORE_ERASURE_FAILED',completed_json=? WHERE id=?",
                    completed,
                    request);
            erasedDeliveries.add(inboxArrival(second.getId(), kind, origin, "T1", body));
            personData.requestErasure(request, administratorId, true, false);
        }
        personData.run(request);
        var erasedRequest = personData.get(request).request();
        assertThat(erasedRequest.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, erasedRequest.getCompletedJson())
                        .get("provider_event"))
                .isEqualTo(resume ? 4L : 3L);
        for (String erased : erasedDeliveries) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, erased))
                    .isZero();
        }
        for (String kept : List.of(foreign, anotherTeam)) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, kept))
                    .isEqualTo(1);
        }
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
                ProviderEvents.from(origin),
                body.getBytes(StandardCharsets.UTF_8))));
        return delivery;
    }

    @Test
    void shouldEraseAccountChoicesAndDerivedProofBeforeMembershipWhenTheAccountDeletesItself() {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://self-erasure.example.test"));
        var actor = users.saveAndFlush(TestUserFactory.createUser(42L, "self-erasure", provider));
        var account = accountFor(actor);
        long accountId = Objects.requireNonNull(account.getId());
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(account);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("self-erasure"));
        var work = modelFixtures.work(workspace, "self-erasure-practice", "scm.pull_request", 42L);
        var result = modelFixtures.result(work, accountId, "Personal result");
        var feedback = modelFixtures.feedback(
                result, FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, "Personal feedback");
        personData.eraseForAccount(accountId);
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

    @Test
    void shouldEraseThePersonsPracticeAuthorshipRateLimitsAndPurgedNamespaceWhenAnAdministratorErasesThem() {
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        long otherId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Other")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("practice-author"));
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        users.saveAndFlush(TestUserFactory.createUser(4242L, "target-login", github));
        link(target, github, "4242", null);
        long personalInstallation = installation("personal-install", "Target-Login", AccountType.USER);
        long activeInstallation = installation("active-personal", "target-login", AccountType.USER);
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE slug='personal-install'");
        // The slug that the login names, which an earlier slug of the workspace was.
        jdbc.update("INSERT INTO workspace_slug_reservation(slug) VALUES ('target-login') ON CONFLICT DO NOTHING");
        // Neither an organization of the same name nor another person's installation is the person's.
        installation("org-install", "target-login", AccountType.ORG);
        installation("other-install", "other-login", AccountType.USER);
        long authored = authoredVersion(workspace, "target-authored", targetId);
        long otherAuthored = authoredVersion(workspace, "other-authored", otherId);
        long corrected = correction(authored, targetId);
        long otherCorrected = correction(otherAuthored, otherId);
        var decisions = PostgreSQLTestContainer.ownerJdbc();
        decisions.update(
                "INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision) VALUES (?,'privacy',3)",
                workspace.getId());
        String action = "INSERT INTO workflow_decision(workspace_id,workflow_key,revision,changed_at,admin_id,setting)"
                + " VALUES (?,'privacy',?,now(),?,'{}')";
        decisions.update(action, workspace.getId(), 1, targetId);
        decisions.update(action, workspace.getId(), 2, otherId);
        List<String> targetBuckets = List.of("review-request:acct:" + targetId, "export:acct:" + targetId);
        List<String> keptBuckets = List.of(
                "review-request:acct:" + otherId,
                "review-request:acct:" + targetId + "0",
                "review-request:ip:192.0.2.7");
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
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("practice_version"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asLong()).isEqualTo(authored);
                    assertThat(row.path("created_by_account_id").asLong()).isEqualTo(targetId);
                });
        assertThat(export.path("stores").path("workflow_decision"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("revision").asInt()).isEqualTo(1);
                    assertThat(row.has("setting")).isFalse();
                    assertThat(row.has("adoption")).isFalse();
                });
        assertThat(export.path("stores").path("practice_version_publication"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("reason").asString()).isEqualTo("Published by " + targetId));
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
                .containsExactlyInAnyOrder(
                        personalInstallation + " Target-Login", activeInstallation + " target-login");

        long afterThePreview = correction(corrected, targetId);
        decisions.update(action, workspace.getId(), 3, targetId);

        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        String author = "SELECT created_by_account_id FROM practice_version WHERE id=?";
        assertThat(jdbc.queryForObject(author, Long.class, authored)).isNull();
        assertThat(jdbc.queryForObject(author, Long.class, otherAuthored)).isEqualTo(otherId);
        assertThat(decisions.queryForList(
                        "SELECT admin_id FROM workflow_decision WHERE workspace_id=? AND workflow_key='privacy' ORDER BY revision",
                        Long.class,
                        workspace.getId()))
                .containsExactly(null, otherId, null);
        assertThat(publication(corrected))
                .as("the publication stays without the person")
                .containsExactly(null, "SAME", "Published by " + targetId, Long.toString(authored));
        assertThat(publication(afterThePreview))
                .as("a publication after the preview loses the person too")
                .containsExactly(null, "SAME", "Published by " + targetId, Long.toString(corrected));
        assertThat(publication(otherCorrected))
                .containsExactly(
                        Long.toString(otherId), "SAME", "Published by " + otherId, Long.toString(otherAuthored));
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
        assertThat(erased.toString()).doesNotContainIgnoringCase("target-login");
        assertThat(erased).containsEntry("account_login", erasedSlug);
        assertThat(jdbc.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
                .doesNotContain("personal-install", "target-login")
                .contains(
                        namespaceReservations.slugToken("personal-install"),
                        namespaceReservations.slugToken("target-login"),
                        erasedSlug);
        assertThat(workspaceSlugs.isAvailable("personal-install"))
                .as("the erased slug stays reserved")
                .isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT display_name FROM connection WHERE id=?", String.class, activeInstallation))
                .as("an active personal workspace keeps its login as its namespace")
                .isEqualTo("target-login");
    }

    /**
     * The person's own workspace still existed when the installation step ran, so the step left it to its purge. It is
     * purged while the request is stopped. The purge takes the login, and the Resume completes the erasure (#5258,
     * #6172).
     */
    @Test
    void shouldEraseTheLoginOfAWorkspacePurgedWhileTheRequestWasStopped() {
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        users.saveAndFlush(TestUserFactory.createUser(4343L, "stopped-login", github));
        link(target, github, "4343", null);
        long kept = installation("stopped-kept", "stopped-login", AccountType.USER);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        // The installation step runs while the workspace exists, then a later store fails.
        runStoppingAtTheAccountStep(requestId, targetId);
        workspaceLifecycle.purgeWorkspace("stopped-kept");

        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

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
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long lookalike = installation("lookalike-pending", "lookalike-pending", AccountType.USER);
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
        long unnamed = installation("unnamed-connection", chosen, AccountType.USER);
        jdbc.update("UPDATE connection SET display_name=NULL WHERE id=?", unnamed);
        jdbc.update(
                "UPDATE workspace w SET status='PURGED' FROM connection c WHERE c.workspace_id=w.id AND c.id=?",
                unnamed);
        users.saveAndFlush(TestUserFactory.createUser(4545L, chosen, github));
        link(target, github, "4545", null);

        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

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
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long connection = installation(
                "own-name-" + UUID.randomUUID().toString().substring(0, 8), "placeholder-login", AccountType.USER);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = loginFormat.formatted(workspaceId);
        jdbc.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        jdbc.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
        long nativeId = 460_000L + workspaceId;
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();

        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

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
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        users.saveAndFlush(TestUserFactory.createUser(4747L, "Owned-Name", github));
        link(target, github, "4747", null);
        long other = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("owned-name"))
                .getId());
        jdbc.update("INSERT INTO workspace_slug_reservation(slug) VALUES ('owned-name') ON CONFLICT DO NOTHING");
        installation("owned-name-install", "Owned-Name", AccountType.USER);
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE slug='owned-name-install'");
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();

        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, other))
                .isEqualTo("owned-name");
        assertThat(jdbc.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
                .as("the other workspace's slug keeps its plain reservation; the erased slug moved to a token")
                .contains("owned-name", namespaceReservations.slugToken("owned-name-install"))
                .doesNotContain("owned-name-install", namespaceReservations.slugToken("owned-name"));
    }

    /** The person erased, and their personal workspace installed with one GitHub connection; returns that connection. */
    private long erasableInstallation(long nativeId, String login, String slug) {
        Account target = accounts.saveAndFlush(new Account("Target"));
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        users.saveAndFlush(TestUserFactory.createUser(nativeId, login, github));
        link(target, github, Long.toString(nativeId), null);
        erasedAccount = Objects.requireNonNull(target.getId());
        return installation(slug, login, AccountType.USER);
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
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldRedactAnAnswerThatReadAResultThatWasAlreadyDeleted() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("deleted-result"));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://answer-erasure.example.test"));
        var reader = users.saveAndFlush(TestUserFactory.createUser(42L, "reader", provider));
        var member = users.saveAndFlush(TestUserFactory.createUser(84L, "member", provider));
        membership(workspace, reader);
        membership(workspace, member);
        long readerId = Objects.requireNonNull(accountFor(reader).getId());
        erasedAccount = Objects.requireNonNull(accountFor(member).getId());
        var conversation = conversations.findOrCreateMain(workspaceId, readerId);
        var turn = conversationTurns.submit(
                workspaceId,
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "What should I check?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        UUID basisId = UUID.randomUUID();
        UUID missingResult = UUID.randomUUID();
        String words = "Check the title.";
        var copied = conversationEntries.append(
                workspaceId,
                conversation.getId(),
                new ConversationEntryDraft(
                                ConversationEntry.Kind.ANSWER,
                                ConversationEntry.Surface.APP,
                                words,
                                piAnswer(words),
                                turn.turn().getId(),
                                null,
                                null)
                        .withBasis(basisId));
        var unrelated = conversationEntries.append(
                workspaceId,
                conversation.getId(),
                entry(ConversationEntry.Kind.ANSWER, "Check the date.", piAnswer("Check the date."))
                        .withBasis(UUID.randomUUID()));
        jdbc.update("""
                INSERT INTO text_source (workspace_id, basis_id, turn_id, source_kind, read_id, via, file)
                VALUES (?, ?, ?, 'RESULT', ?, 'LOAD', '')
                """, workspaceId, basisId, turn.turn().getId(), missingResult.toString());

        assertThat(conversationTimeline.entries(workspaceId, readerId, null, 20).content())
                .filteredOn(message -> message.id().equals(copied.getId()))
                .extracting(ConversationEntryDTO::text)
                .containsExactly(words);

        eraseAndComplete(previewErasure());

        assertThat(conversationEntryRepository.findById(copied.getId()).orElseThrow())
                .satisfies(answer -> {
                    assertThat(answer.isRedacted()).isTrue();
                    assertThat(answer.getText()).doesNotContain(words);
                });
        assertThat(conversationEntryRepository.isShown(workspaceId, unrelated.getId()))
                .isTrue();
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
        long connection = erasableInstallation(4848L, "purged-later", "purged-later-install");
        UUID requestId = previewErasure();

        eraseAndComplete(requestId);

        assertThat(namespace(connection))
                .as("the live workspace keeps its login and waits for its purge")
                .containsEntry("account_login", "purged-later")
                .containsEntry("pending", true)
                .containsEntry("awaiting", 1L)
                .containsEntry("erased", false);

        workspaceLifecycle.purgeWorkspace("purged-later-install");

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
        erasableInstallation(4948L, "installed-meanwhile", "installed-first");
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        runStoppingAtTheAccountStep(requestId, erasedAccount);

        long connection = reportedInstallation(4948L, "installed-meanwhile");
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
        erasableInstallation(4949L, "installed-later", "installed-before");
        eraseAndComplete(previewErasure());

        long connection = reportedInstallation(4949L, "installed-later");

        assertThat(namespace(connection))
                .as("the live workspace keeps its login and waits for its purge")
                .containsEntry("account_login", "installed-later")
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
        erasableInstallation(4950L, "taken-over", "taken-over-before");
        eraseAndComplete(previewErasure());

        long connection = reportedInstallation(4951L, "taken-over");
        workspaceLifecycle.purgeWorkspace(String.valueOf(namespace(connection).get("slug")));

        assertThat(namespace(connection))
                .containsEntry("account_login", "taken-over")
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L)
                .containsEntry("erased", false);
    }

    /** The settings of a token connection hold the provider's ID of the person's account, which names the login. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseTheAccountIdThatATokenConnectionOfAPurgedPersonalWorkspaceStores(boolean purgedFirst) {
        String slug = "token-account-" + purgedFirst;
        long connection = erasableInstallation(4747L, "token-account", slug);
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4747L));
        connections.saveAndFlush(token);
        String settings = "SELECT config::text FROM connection WHERE id=?";
        assertThat(jdbc.queryForObject(settings, String.class, connection)).contains("4747");
        if (purgedFirst) workspaceLifecycle.purgeWorkspace(slug);
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("account_id").asString()).isEqualTo("4747"));

        eraseAndComplete(requestId);
        if (!purgedFirst) workspaceLifecycle.purgeWorkspace(slug);

        assertThat(namespace(connection)).containsEntry("erased", true);
        assertThat(jdbc.queryForObject(settings, String.class, connection))
                .contains("GITHUB_PAT")
                .doesNotContain("4747");
    }

    /**
     * GitHub renamed the account, and another person took the login, so the row of the person holds a stand-in. The
     * workspace did not follow, so only the stored ID still names the person.
     */
    @Test
    void shouldFindTheWorkspaceOfARenamedAccountByTheIdThatItsTokenConnectionStores() {
        long connection = erasableInstallation(4545L, "present-login", "renamed-token-install");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4545L));
        token.setDisplayName("former-login");
        connections.saveAndFlush(token);
        jdbc.update(
                "UPDATE workspace SET account_login='former-login' WHERE id=(SELECT workspace_id FROM connection WHERE id=?)",
                connection);
        jdbc.update("UPDATE \"user\" SET login='RENAMED_'||id WHERE native_id=4545");
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("id").asLong()).isEqualTo(connection));

        eraseAndComplete(requestId);
        workspaceLifecycle.purgeWorkspace("renamed-token-install");

        assertThat(namespace(connection))
                .containsEntry("connection_name", "Erased connection")
                .containsEntry("erased", true);
    }

    /** The step leaves the namespace of a workspace that is no person's, so the erasure must not wait for it. */
    @Test
    void shouldCompleteWhenAWorkspaceOfAnOrganizationStoresThePersonsAccountId() {
        long connection = erasableInstallation(4949L, "organization-login", "organization-install");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4949L));
        connections.saveAndFlush(token);
        jdbc.update(
                "UPDATE workspace SET account_type='ORG' WHERE id=(SELECT workspace_id FROM connection WHERE id=?)",
                connection);

        eraseAndComplete(previewErasure());

        assertThat(namespace(connection))
                .containsEntry("account_login", "organization-login")
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L);
    }

    /** The former owner of the login renamed their account, and the person of this request took the login. */
    @Test
    void shouldLeaveTheWorkspaceOfAnotherAccountThatHadThePersonsLogin() {
        long connection = erasableInstallation(4343L, "taken-login", "taken-login-install");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4242L));
        connections.saveAndFlush(token);
        UUID requestId = previewErasure();
        var export = PersonDataBundles.of(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account")).isEmpty();

        eraseAndComplete(requestId);

        assertThat(namespace(connection))
                .containsEntry("account_login", "taken-login")
                .containsEntry("pending", false)
                .containsEntry("awaiting", 0L);
    }

    /** The app is installed again on the live workspace after the erasure completed, which gives it a new connection. */
    @Test
    void shouldEraseAConnectionThatCameAfterTheRequestAtThePurge() {
        long before = erasableInstallation(4444L, "installed-again", "installed-again-install");
        eraseAndComplete(previewErasure());
        jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", before);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, before));
        var again = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(4444L, null));
        again.setDisplayName("installed-again");
        long after = Objects.requireNonNull(connections.saveAndFlush(again).getId());

        workspaceLifecycle.purgeWorkspace("installed-again-install");

        assertThat(jdbc.queryForList(
                        "SELECT display_name FROM connection WHERE id IN (?, ?)", String.class, before, after))
                .containsExactly("Erased connection", "Erased connection");
    }

    @Test
    void shouldExportTheAccountIdBesideAConnectionThatThisVersionCannotRead() {
        long connection = erasableInstallation(4646L, "token-beside", "token-beside-install");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4646L));
        connections.saveAndFlush(token);
        jdbc.update(
                "INSERT INTO connection(workspace_id, kind, credentials_associated_data, state, config)"
                        + " SELECT workspace_id, 'FIGMA', 'unreadable', 'ACTIVE', '{\"mode\":\"FIGMA\"}'"
                        + " FROM connection WHERE id=?",
                connection);

        try {
            var export = PersonDataBundles.of(
                    exportRunner,
                    personData,
                    Objects.requireNonNull(transactions.getTransactionManager()),
                    previewErasure());

            assertThat(export.path("stores").path("installation_account"))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.path("id").asLong()).isEqualTo(connection);
                        assertThat(row.path("account_id").asString()).isEqualTo("4646");
                    });
        } finally {
            ConnectionFixtures.deleteUnreadable(jdbc, token.getWorkspaceId());
        }
    }

    /** #6172: a row key names the workspace too, so a connection deleted before the step still marks it. */
    @Test
    void shouldLeaveTheWorkspaceOfAConnectionDeletedBeforeTheStepToItsPurge() {
        long connection = erasableInstallation(4949L, "deleted-connection", "deleted-connection-install");
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        jdbc.update("DELETE FROM connection WHERE id=?", connection);

        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        workspaceLifecycle.purgeWorkspace("deleted-connection-install");

        assertThat(jdbc.queryForMap(
                        "SELECT account_login, namespace_erased_at IS NOT NULL AS erased FROM workspace WHERE id=?",
                        workspaceId))
                .containsEntry("account_login", "erased-" + workspaceId)
                .containsEntry("erased", true);
    }

    /** #6172: the step renames a workspace once; running it again over the same rows changes nothing. */
    @Test
    void shouldRenameAnErasedWorkspaceOnlyOnce() {
        long connection = erasableInstallation(5050L, "renamed-once", "renamed-once-install");
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
        UUID requestId = previewErasure();
        eraseAndComplete(requestId);
        var first = namespace(connection);
        var store = TestDataOwner.contributors(catalogs).stream()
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
        long connection = installation("kept-namespace", "kept-namespace", AccountType.USER);

        workspaceLifecycle.purgeWorkspace("kept-namespace");

        assertThat(namespace(connection))
                .containsEntry("account_login", "kept-namespace")
                .containsEntry("erased", false);
    }

    /**
     * #6172: a purge holds the workspace while the erasure's step runs. The step waits for the purge, then finds the
     * workspace purged with nothing left for it, and erases the namespace itself, once.
     */
    @Test
    void shouldEraseTheNamespaceOnceWhenAPurgeHoldsTheWorkspaceDuringTheStep() throws Exception {
        long connection = erasableInstallation(5151L, "held-by-purge", "held-by-purge-install");
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        ErasureFixtures.pastTheOpenWrites(jdbc, requestId);
        var purge = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForObject("SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, workspaceId);
            jdbc.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
        });
        var pass = CompletableFuture.runAsync(() -> personData.run(requestId));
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
    @ParameterizedTest
    @ValueSource(strings = {"erased-%d", "Erased-%d", "erased_%d"})
    void shouldNeverTakeThePersonsOwnLoginWhenAResumeRunsTheInstallationStepAgain(String loginFormat) {
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        Account target = accounts.saveAndFlush(new Account("Target"));
        long targetId = Objects.requireNonNull(target.getId());
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long connection = installation("own-name-" + suffix, "placeholder-login", AccountType.USER);
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = loginFormat.formatted(workspaceId);
        jdbc.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        jdbc.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
        long nativeId = 470_000L + workspaceId;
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
        var ownerJdbc = PostgreSQLTestContainer.ownerJdbc();
        ownerJdbc.execute("""
                CREATE FUNCTION test_stop_user_step() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'test stops the user step'; END $$;
                CREATE TRIGGER test_stop_user_step BEFORE UPDATE ON "user"
                   FOR EACH ROW WHEN (NEW.id=%d)
                   EXECUTE FUNCTION test_stop_user_step();
                """.formatted(userId));
        String firstName;
        long added;
        try {
            personData.requestErasure(requestId, administratorId, false, false);
            personData.run(requestId);
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
            firstName = Objects.requireNonNull(
                    jdbc.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, workspaceId));
            added = installation("own-name-added-" + suffix, login, AccountType.USER);
            jdbc.update(
                    "UPDATE workspace w SET status='PURGED' FROM connection c WHERE c.workspace_id=w.id AND c.id=?",
                    added);
            personData.requestErasure(requestId, administratorId, false, false);
        } finally {
            ownerJdbc.execute("DROP TRIGGER test_stop_user_step ON \"user\"; DROP FUNCTION test_stop_user_step();");
        }
        personData.run(requestId);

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
        var ownerJdbc = PostgreSQLTestContainer.ownerJdbc();
        ownerJdbc.execute("""
                CREATE FUNCTION test_stop_account_step() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'test stops the account step'; END $$;
                CREATE TRIGGER test_stop_account_step BEFORE UPDATE ON account
                   FOR EACH ROW WHEN (NEW.id=%d AND NEW.status='DELETED')
                   EXECUTE FUNCTION test_stop_account_step();
                """.formatted(accountId));
        try {
            personData.run(requestId);
        } finally {
            ownerJdbc.execute(
                    "DROP TRIGGER test_stop_account_step ON account; DROP FUNCTION test_stop_account_step();");
        }
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
    }

    /** A workspace installed on a provider account with this login, and its GitHub connection. */
    private long installation(String slug, String login, AccountType type) {
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAccountLogin(login);
        workspace.setAccountType(type);
        workspace = workspaces.saveAndFlush(workspace);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(1L, null));
        connection.setDisplayName(login);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    /** GitHub reports an installation on a personal account; returns the connection of the workspace that it gets. */
    private long reportedInstallation(long nativeId, String login) {
        var reported = installationBinding.report(new InstallationData(
                900_000L + nativeId, nativeId, login, GitHubAccountType.USER, null, List.of(), null));
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM connection WHERE workspace_id=?", Long.class, reported.workspaceId()));
    }

    /** A later version of the practice that the person published as a correction of the given one. */
    private static long correction(long versionId, long accountId) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long corrected = Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, tried)
                SELECT workspace_id, practice_id, number + 1, definition, true
                FROM practice_version WHERE id = ? RETURNING id
                """, Long.class, versionId));
        owner.update("""
                INSERT INTO practice_version_publication(practice_version_id, workspace_id, practice_id,
                    compared_version_id, published_at, published_by_account_id, channel, test_state, expectation, reason)
                SELECT id, workspace_id, practice_id, ?, now(), ?, 'WEB', 'NOT_TESTED', 'SAME', ?
                FROM practice_version WHERE id = ?
                """, versionId, accountId, "Published by " + accountId, corrected);
        return corrected;
    }

    private static List<@Nullable String> publication(long versionId) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        "SELECT published_by_account_id, expectation, reason, compared_version_id"
                                + " FROM practice_version_publication"
                                + " WHERE practice_version_id = ?",
                        (rs, row) -> Arrays.<@Nullable String>asList(
                                rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                        versionId)
                .getFirst();
    }

    private long authoredVersion(Workspace workspace, String slug, long accountId) {
        var kind = new ItemKind("scm.pull_request");
        var definition = DefinitionTestFixtures.withLineNotes(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(kind, slug, "Check the authored practice.", null),
                        new ReviewOn(List.of(), Map.of())),
                false);
        var practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, kind, definition, null, 0, accountId));
        return Objects.requireNonNull(practice.getCurrentVersion().getId());
    }

    @Test
    void shouldEraseNotMetResultsAndTheirProblemsWithoutTouchingAnotherPersonsResult() {
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long targetId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Target")).getId());
        long otherId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Other")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("privacy-not-met"));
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
        personData.run(requestId);

        var receipt = personData.get(requestId).request();
        Long remainingResults =
                jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, targetResult.getId());
        Long remainingProblems =
                jdbc.queryForObject("SELECT count(*) FROM problem WHERE about_account_id=?", Long.class, targetId);
        assertThat(receipt.getState())
                .as(
                        "erasure failure: %s; result rows=%s; problem rows=%s",
                        receipt.getFailureCode(), remainingResults, remainingProblems)
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(remainingResults).isZero();
        assertThat(remainingProblems).isZero();
        Map<String, Long> erased = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        assertThat(erased).containsEntry("result", 1L).containsEntry("problem", 1L);
        for (String proof : List.of("sighting", "evidence"))
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + proof + " WHERE result_id=?", Long.class, targetResult.getId()))
                    .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id=?", Long.class, otherResult.getId()))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM problem p JOIN sighting s ON s.problem_id=p.id WHERE s.result_id=?",
                        Long.class,
                        otherResult.getId()))
                .isOne();
    }

    @Test
    void shouldRedactAnErasedAdministratorFromMarksAndDecisionsOnAnotherPersonsWorkAndKeepTheHistory() {
        Account operator = new Account("Operator");
        operator.setAppRole(Account.AppRole.APP_ADMIN);
        long operatorId = Objects.requireNonNull(accounts.saveAndFlush(operator).getId());
        long deciderId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Decider")).getId());
        long developerId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Developer")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("decision-history"));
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
        personData.run(requestId);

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
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        jdbc.update("UPDATE feedback SET state='UNCONFIRMED' WHERE id=?", fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        assertThat(preview.externalDeliveries())
                .contains(new ExternalDelivery(
                        fixture.workspaceId(), "https://privacy-gitlab.example.com/team/repo/-/merge_requests/19"));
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
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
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
        assertThat(listed.externalDeliveries()).contains(new ExternalDelivery(fixture.workspaceId(), "note-late"));
        personData.requestErasure(request, fixture.administratorId(), true, false);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
    }

    /**
     * #6793: a copy that appears after the administrator confirmed the erasure stops it, as one that Resume finds. No
     * store has run then, and the next confirmation covers the copy.
     */
    @Test
    void shouldStopBeforeTheFirstStepForACopyThatAppearedAfterTheAdmission() {
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        // The fixture's own copy is an unresolved write, which no resume could erase.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-19'"
                                + " WHERE owner_id=?",
                        fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        lateCopy(fixture);

        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo(PersonDataService.WAITING_FOR_ADMINISTRATOR);
        assertThat(stopped.request().getCompletedJson())
                .as("no store has a receipt")
                .isEqualTo("{}");
        assertThat(stopped.externalDeliveries()).contains(new ExternalDelivery(fixture.workspaceId(), "note-late"));

        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: the request froze the copy before its post, so the copy's row was selected but no page listed a comment.
     * The confirmation does not cover the comment.
     */
    @Test
    void shouldStopBeforeTheFirstStepForAFrozenCopyThatWasPostedAfterTheAdmission() {
        var fixture = plannedCopyFixture();
        UUID request = admitWithAPlannedCopy(fixture);
        post(fixture);

        personData.run(request);

        assertStoppedForThePostedCopy(fixture, request);
        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: a page that was open before the post lacks the copy, so a Resume before the second selection refuses it
     * once. The next Resume confirms it, and the second selection does not stop for it again.
     */
    @Test
    void shouldFinishWhenAResumeListedTheFrozenCopyThatWasPostedAfterTheAdmission() {
        var fixture = plannedCopyFixture();
        UUID request = admitWithAPlannedCopy(fixture);
        stopAtTheLimit(request);
        post(fixture);

        assertThatThrownBy(() -> personData.requestErasure(request, fixture.administratorId(), true, false))
                .isInstanceOf(ExternalCopiesFoundOnResume.class)
                .hasMessageContaining("note-19");
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);

        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** #6793: without a record, a Resume compares with what the request lists now, so its confirmation is enough. */
    @Test
    void shouldResumeAStoppedRequestThatAnEarlierReleaseAdmittedWithOneConfirmation() {
        var fixture = plannedCopyFixture();
        post(fixture);
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        jdbc.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);
        stopAtTheLimit(request);

        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * #6793: the request stops in its admission, so no pass selects again before a Resume. A row that an open sync
     * commits meanwhile stays for that Resume, also when the sweep runs first.
     */
    @Test
    void shouldCountTheRowOfAnOpenSyncWhenTheRequestWasAdmittedAsStopped() throws Exception {
        var fixture = plannedCopyFixture();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='WRITE_STARTED',write_started_at=CURRENT_TIMESTAMP WHERE owner_id=?",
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

        beans.getBean(ScmRestrictedIdentitySweep.class).repairAll();

        // The delivery check proved the copy absent.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='FAILED',readback='ABSENT' WHERE owner_id=?",
                        fixture.feedbackId());
        personData.requestErasure(request, fixture.administratorId(), false, false);
        personData.run(request);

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
        var fixture = plannedCopyFixture();
        post(fixture);
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        jdbc.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);

        personData.run(request);

        assertStoppedForThePostedCopy(fixture, request);
        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);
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
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE comment_placement SET state='WRITE_STARTED',write_started_at=CURRENT_TIMESTAMP"
                                        + " WHERE owner_id=? AND state='PLANNED'",
                                fixture.feedbackId()))
                .isOne();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-19'"
                                + " WHERE owner_id=?",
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
                .containsExactly(new ExternalDelivery(fixture.workspaceId(), "note-19"));
    }

    /** A posted copy of the fixture's feedback, whose record committed after the preview and the admission. */
    private void lateCopy(ExternalInspectionFixture fixture) {
        var late = FeedbackIds.copy(fixture.feedbackId(), FeedbackCopyKind.SUMMARY, 1);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,write_started_at,posted_at,external_ref,created_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',1,'POSTED',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'note-late',CURRENT_TIMESTAMP)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at,posted_at,external_ref)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_key,write_marker,write_started_at,posted_at,external_ref FROM sample JOIN stored USING(id)
                """,
                        late,
                        fixture.workspaceId(),
                        fixture.feedbackId(),
                        late.toString(),
                        FeedbackTestMarkers.copyMarker(late));
    }

    @Test
    void shouldRejectAnOldPreviewWhenAProviderCopyReceiptChanges() {
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET"
                                + " state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-99'"
                                + " WHERE owner_id=?",
                        fixture.feedbackId());
        assertThatThrownBy(() ->
                        personData.requestErasure(preview.request().getId(), fixture.administratorId(), true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("preview scope changed");
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.PREVIEW);
    }

    @Test
    void shouldSuppressSelectedJobsAndRevokeCredentialsWhenErasureFinishes() {
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-99' WHERE"
                                + " owner_id=?",
                        fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.providerId(), "42", null)));
        personData.requestErasure(preview.request().getId(), fixture.administratorId(), true, false);
        assertThat(removals.held(Removals.Held.REVIEW_JOB, Set.of(fixture.jobId())))
                .containsExactly(fixture.jobId());
        personData.run(preview.request().getId());
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(removals.held(Removals.Held.REVIEW_JOB, Set.of(fixture.jobId())))
                .isEmpty();
        assertThat(agentJobRepository.findById(fixture.jobId())).isEmpty();
    }

    @Test
    void shouldDetachTheLedgerRowThatCancellingARunningSelectedJobSettlesWhenErasureRuns() throws Exception {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://running-usage.example.test"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "running-usage", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("running-usage"));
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
        var otherWorkspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("running-usage-other"));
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
        personData.run(requestId);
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

    private ExternalInspectionFixture externalInspectionFixture(@Nullable String reviewedWorkUrl) {
        return externalInspectionFixture(FeedbackCopyState.WRITE_STARTED, reviewedWorkUrl);
    }

    /** The fixture's copy before its send: nothing is outside Hephaestus. */
    private ExternalInspectionFixture plannedCopyFixture() {
        return externalInspectionFixture(FeedbackCopyState.PLANNED, null);
    }

    private ExternalInspectionFixture externalInspectionFixture(
            FeedbackCopyState state, @Nullable String reviewedWorkUrl) {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://privacy-gitlab.example.com"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "display-only", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("external-inspection"));
        var work = modelFixtures.work(workspace, "external-inspection-" + workspace.getId(), "scm.pull_request", 42L);
        var result = modelFixtures.result(
                work, Objects.requireNonNull(accountFor(target).getId()), "Inspection result");
        var feedback =
                modelFixtures.feedback(result, FeedbackDestination.ON_WORK, FeedbackState.READY, "Prepared feedback");
        var job = work.job();
        jdbc.update("""
            INSERT INTO agent_action(id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,state,payload,subject_account_id,
              max_attempts,next_attempt_at,created_at,updated_at, wanted, seen)
            SELECT uuidv7(),f.workspace_id,'WORK_COMMENT','POST','feedback:' || f.id,'feedback:' || f.id || ':1:POST',
              'v0:' || gen_random_uuid(), 'ADMITTED',jsonb_build_object('feedbackId',f.id),f.person_account_id,8,CURRENT_TIMESTAMP + INTERVAL '1 day',
              CURRENT_TIMESTAMP,CURRENT_TIMESTAMP, 'PRESENT', 'NOTHING'
              FROM feedback f WHERE f.workspace_id=? AND f.id=?
            """, workspace.getId(), feedback.getId());
        var copyId = FeedbackIds.copy(feedback.getId(), FeedbackCopyKind.SUMMARY, 0);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,body,write_key,write_marker,write_started_at,external_url,created_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,?,NULL,?,?,CASE WHEN ? THEN CURRENT_TIMESTAMP END,?,CURRENT_TIMESTAMP)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at,external_url)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,write_key,write_marker,write_started_at,external_url FROM sample JOIN stored USING(id)
                """,
                        copyId,
                        workspace.getId(),
                        feedback.getId(),
                        state.name(),
                        copyId.toString(),
                        FeedbackTestMarkers.copyMarker(copyId),
                        state == FeedbackCopyState.WRITE_STARTED,
                        reviewedWorkUrl);
        return new ExternalInspectionFixture(
                Objects.requireNonNull(administrator.getId()),
                Objects.requireNonNull(provider.getId()),
                Objects.requireNonNull(workspace.getId()),
                job.getId(),
                feedback.getId());
    }

    private record ExternalInspectionFixture(
            long administratorId, long providerId, long workspaceId, UUID jobId, UUID feedbackId) {}

    /** An erasure admitted by the release before repository readers existed froze no selection for their store. */
    @Test
    void shouldCompleteAnErasureAdmittedBeforeRepositoryReadersHadAStore() {
        var administrator = new Account("Reader store transition administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(accounts.saveAndFlush(new Account("Person admitted before readers"))
                .getId());
        var preview = personData.preview(administratorId, person, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, administratorId, true, false);
        jdbc.update(
                "UPDATE person_data_request SET selections_json=(CAST(selections_json AS jsonb)"
                        + " - 'resource_reader')::text WHERE id=?",
                id);

        personData.run(id);

        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void erasesTargetAcrossTwoWorkspacesAndEveryRegisteredStoreWithoutTouchingAnotherPerson() throws Exception {
        IdentityProvider scm = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://privacy-gitlab.example.com"));
        IdentityProvider slack =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        Account administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        Account targetAccount = new Account("Target");
        targetAccount.setPrimaryEmail("person-all-stores-canary@example.test");
        targetAccount.setPrimaryEmailVerifiedAt(Instant.now());
        targetAccount.setTimeZone("Europe/Berlin");
        targetAccount.setAiChoice(AiChoice.CLOUD);
        targetAccount.setAiChoiceAt(Instant.now());
        targetAccount.setAiChoiceWording("2026-12-23");
        targetAccount.setPublicActivityVisible(true);
        targetAccount.setPasskeyUserHandle(PersonErasureAllStoresFixture.CANARY);
        targetAccount.setPasskeyProtectionEnabled(true);
        targetAccount.setPasskeyRecoveryRequired(true);
        targetAccount.setFirstAgreementAnsweredAt(Instant.now());
        targetAccount = accounts.saveAndFlush(targetAccount);
        Account otherAccount = accounts.saveAndFlush(new Account("Other"));
        var nonceWorkspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("privacy-nonce"));
        var targetOAuthBinding = new ConnectAttempt(
                nonceWorkspace.getId(),
                IntegrationKind.GITHUB,
                Instant.now().truncatedTo(ChronoUnit.SECONDS),
                Objects.requireNonNull(targetAccount.getId()));
        oauthNonces.issue(
                "nonce-credential-canary",
                nonceWorkspace.getId(),
                IntegrationKind.GITHUB,
                targetOAuthBinding.issuedAt(),
                targetOAuthBinding.actorAccountId());
        UUID targetTokenId = UUID.randomUUID();
        var targetToken = new IssuedJwt(
                targetTokenId,
                Objects.requireNonNull(targetAccount.getId()),
                Instant.now(),
                Instant.now().plusSeconds(3600));
        issuedTokens.saveAndFlush(targetToken);
        UUID targetSession = UUID.randomUUID();
        UUID otherSession = UUID.randomUUID();
        for (var entry :
                Map.of(targetSession, targetAccount, otherSession, otherAccount).entrySet()) {
            jdbc.update("""
                INSERT INTO client_session(id,account_id,client_kind,client_id,session_expires_at,auth_time,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','privacy-client',CURRENT_TIMESTAMP+INTERVAL '1 hour',
                    CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, entry.getKey(), entry.getValue().getId());
            jdbc.update("""
                INSERT INTO client_sign_in_handoff(code_hash,account_id,client_kind,client_id,redirect_uri,
                    code_challenge,session_expires_at,auth_time,expires_at,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','privacy-client','https://client.example.test/callback',
                    'pkce-credential-canary',CURRENT_TIMESTAMP+INTERVAL '1 hour',CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP+INTERVAL '60 seconds',CURRENT_TIMESTAMP)
                """, entry.getKey().toString(), entry.getValue().getId());
            jdbc.update(
                    """
                    INSERT INTO mcp_client_grant(id,workspace_id,account_id,client_id,client_name,redirect_uri,resource,
                        scopes,code_challenge,state,status,client_session_id,expires_at,created_at,approved_at)
                    VALUES (?,?,?,'https://client.example.test/client.json','Privacy client',
                        'http://127.0.0.1:53111/callback','https://hephaestus.example.test/api/workspaces/privacy-nonce/mcp',
                        'practices:read','pkce-credential-canary','state-credential-canary','ACTIVE',?,
                        CURRENT_TIMESTAMP+INTERVAL '1 hour',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                    """,
                    UUID.randomUUID(),
                    nonceWorkspace.getId(),
                    entry.getValue().getId(),
                    entry.getKey());
        }
        User target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", scm));
        User other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", scm));
        link(targetAccount, scm, "42", null);
        link(otherAccount, scm, "84", null);
        var recorder = new ExactPersonDataCopyRecorder();
        var evidenceLayout = new FabricLayout(evidenceRoot.toString());
        var workerReceipts = new EvidenceReceipts(evidenceLayout, jdbc, mapper, copyFence);
        var workerCaptures = new EvidenceCaptures(
                evidenceLayout,
                jdbc,
                mapper,
                recorder,
                copyFence,
                workerReceipts,
                new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                transactions,
                beans.getBean(AgentRuns.class));
        var worker = new EvidenceFolderPersonDataCatalog(
                evidenceLayout,
                jdbc,
                namedJdbc,
                mapper,
                recordedWork,
                beans.getBeanProvider(PrivateFeedbackCalls.class),
                new DefaultListableBeanFactory().getBeanProvider(ReviewAttemptCustody.class),
                new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                new DefaultListableBeanFactory().getBeanProvider(SandboxGatewaySessions.class),
                lifecycles,
                new DefaultListableBeanFactory().getBeanProvider(UnattributedResults.class),
                new DefaultListableBeanFactory().getBeanProvider(CalibrationCleanup.class));
        List<Path> targetFolders = new ArrayList<>();
        List<Path> otherFolders = new ArrayList<>();
        List<DerivedConversation> targetDerived = new ArrayList<>();
        List<DerivedConversation> otherDerived = new ArrayList<>();
        List<Long> sharedThreads = new ArrayList<>();
        List<ConversationFeedbackCopy> copiedFeedback = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String team = "T" + index;
            Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("privacy-" + index));
            connections.saveAndFlush(
                    new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, null, null)));
            link(targetAccount, slack, "UTARGET", team);
            link(otherAccount, slack, "UOTHER", team);
            membership(workspace, target);
            membership(workspace, other);
            jdbc.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        acting_account_id,entity_type,entity_id,action,changed_keys)
                    VALUES (CURRENT_TIMESTAMP,?,'IMPERSONATED',?,?,'WORKSPACE_VISIBILITY',?,'UPDATED',ARRAY['visibility'])
                    """,
                    workspace.getId(),
                    otherAccount.getId(),
                    targetAccount.getId(),
                    workspace.getId().toString());
            jdbc.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        entity_type,entity_id,action,changed_keys,old_value,new_value)
                    VALUES (CURRENT_TIMESTAMP,?,'USER',?,'WORKSPACE_ROLE',?,'UPDATED',ARRAY['role'],
                        '{"role":"MEMBER","hidden":false}'::jsonb,'{"role":"ADMIN","hidden":false}'::jsonb)
                    """,
                    workspace.getId(),
                    administrator.getId(),
                    Objects.requireNonNull(targetAccount.getId()).toString());
            jdbc.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        entity_type,entity_id,action,changed_keys)
                    VALUES (CURRENT_TIMESTAMP,?,'USER',?,'ACTIVITY_AUTOMATION',?,'UPDATED',ARRAY['treatAsAutomation'])
                    """,
                    workspace.getId(),
                    administrator.getId(),
                    Objects.requireNonNull(target.getId()).toString());
            SlackThread shared = slackThread(workspace, team, "100.1", target, other);
            sharedThreads.add(shared.getId());
            message(workspace, team, "100.1", "100.1", "UTARGET", target, "Target's collected work");
            message(workspace, team, "100.1", "200.1", "UOTHER", other, "Other person's shared reply");
            SlackThread unrelated = slackThread(workspace, team, "300.1", other);
            message(workspace, team, "300.1", "300.1", "UOTHER", other, "Unrelated conversation");
            targetDerived.add(seedDerivedConversation(workspace, shared.getId(), target, index == 1));
            otherDerived.add(seedDerivedConversation(workspace, unrelated.getId(), other));
            copiedFeedback.add(seedFeedbackCopy(targetDerived.getLast(), otherDerived.getLast()));
            targetFolders.add(captureMountedEvidence(
                    worker, workerReceipts, workerCaptures, recorder, targetDerived.getLast(), target));
            otherFolders.add(captureMountedEvidence(
                    worker, workerReceipts, workerCaptures, recorder, otherDerived.getLast(), other));
        }
        Stream.concat(targetDerived.stream(), otherDerived.stream()).forEach(derived -> {});

        for (var derived : targetDerived) {
            var result = practiceResultRepository
                    .findById(derived.practiceResultIds().getFirst())
                    .orElseThrow();
            resultMarks.saveAndFlush(ResultMark.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(result.getWorkspaceId())
                    .resultId(result.getId())
                    .createdById(Objects.requireNonNull(administrator.getId()))
                    .reason("Correction before access request")
                    .createdAt(Instant.now())
                    .build());
        }
        var allStores = new PersonErasureAllStoresFixture(jdbc);
        allStoresFixture = allStores;
        var firstDerived = targetDerived.getFirst();
        long firstWorkspace = firstDerived.workspaceId();
        recordMixedContext(otherDerived.getFirst());
        var firstResult = practiceResultRepository
                .findById(firstDerived.practiceResultIds().getFirst())
                .orElseThrow();
        var onWork = modelFixtures.feedback(
                firstResult,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + target.getId());
        var subject = new PersonErasureAllStoresFixture.Subject(
                Objects.requireNonNull(targetAccount.getId()),
                target.getId(),
                Objects.requireNonNull(scm.getId()),
                firstWorkspace,
                firstResult.getReviewId(),
                firstDerived.jobId(),
                firstResult.getId(),
                onWork.getId());
        allStores.seed(subject);
        long otherId = Objects.requireNonNull(otherAccount.getId());
        allStores.seedRuntime(subject, otherId);
        var author = new PersonIdentity(
                Objects.requireNonNull(other.getProviderId()),
                other.getNativeId().toString(),
                null);
        var otherCases = targetDerived.stream()
                .map(derived -> allStores.seedCaseOf(otherId, derived.workspaceId(), author, mapper))
                .toList();
        var secondWork = modelFixtures.feedback(
                practiceResultRepository
                        .findById(targetDerived.getLast().practiceResultIds().getFirst())
                        .orElseThrow(),
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + target.getId());
        var otherWork = modelFixtures.feedback(
                practiceResultRepository
                        .findById(otherDerived.getLast().practiceResultIds().getFirst())
                        .orElseThrow(),
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + other.getId());
        for (var work : List.of(secondWork, otherWork)) {
            jdbc.update("""
                WITH stored AS (
                  INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position)
                  VALUES (gen_random_uuid(),?,?, 'SUMMARY',0) RETURNING id,workspace_id,feedback_id
                )
                INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state)
                SELECT id,workspace_id,feedback_id,'PRESENT','NOTHING','PLANNED' FROM stored
                """, work.getWorkspaceId(), work.getId());
        }
        allStores.seedScm(target.getId(), Objects.requireNonNull(scm.getId()), 997000L);
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var githubUser = users.saveAndFlush(TestUserFactory.createUser(4242L, "target-github", github));
        link(targetAccount, github, "4242", null);
        allStores.seedScm(githubUser.getId(), Objects.requireNonNull(github.getId()), 998000L);
        allStores.seedProviderEvent(firstWorkspace, 4242L, PersonErasureAllStoresFixture.CANARY);
        long readerConnection = WorkspaceTestFixtures.retainedSource(firstWorkspace);
        allStores.seedResourceReader(
                firstWorkspace, readerConnection, Objects.requireNonNull(github.getId()), 4242L, 998500L);
        installation("all-stores-personal", "target-github", AccountType.USER);
        // GitHub App installations: the target's own that no admin adopted, the target's adopted one, a decision
        // that the target made as an admin, and another person's own.
        String installationRow = """
            INSERT INTO github_installation
              (installation_id, account_id, account_login, account_type, status, received_at, decided_by_account_id)
            VALUES (?, ?, ?, ?, ?, now(), ?)
            """;
        jdbc.update(installationRow, 991001L, 4242L, "target-github", "USER", "PENDING", null);
        jdbc.update(installationRow, 991002L, 4242L, "target-github", "USER", "ADOPTED", null);
        jdbc.update(installationRow, 991003L, 7777L, "decided-org", "ORGANIZATION", "DECLINED", targetAccount.getId());
        jdbc.update(installationRow, 991004L, 8484L, "other-github", "USER", "PENDING", null);
        var outline = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OUTLINE, "https://privacy-outline.example.test"));
        String outlineSubject = "00000000-0000-4000-8000-000000000042";
        link(targetAccount, outline, outlineSubject, null);
        var outlineConnection = connections.saveAndFlush(new Connection(
                firstWorkspace, IntegrationKind.OUTLINE, new OutlineConfig(outline.getServerUrl(), "privacy-team")));
        allStores.seedOutline(firstWorkspace, Objects.requireNonNull(outlineConnection.getId()), outlineSubject);
        var otherSourceRows = new PersonErasureAllStoresFixture(jdbc, 995100L);
        otherSourceRows.seedScm(other.getId(), Objects.requireNonNull(scm.getId()), 997400L);
        var otherGitHub = users.saveAndFlush(TestUserFactory.createUser(8484L, "other-github", github));
        link(otherAccount, github, "8484", null);
        otherSourceRows.seedScm(otherGitHub.getId(), Objects.requireNonNull(github.getId()), 998100L);
        otherSourceRows.seedProviderEvent(firstWorkspace, 8484L, "other-github");
        otherSourceRows.seedResourceReader(
                firstWorkspace, readerConnection, Objects.requireNonNull(github.getId()), 8484L, 998600L);
        String otherOutlineSubject = "00000000-0000-4000-8000-000000000084";
        link(otherAccount, outline, otherOutlineSubject, null);
        otherSourceRows.seedOutline(
                firstWorkspace, Objects.requireNonNull(outlineConnection.getId()), otherOutlineSubject, 999100L);
        var preservedSourceRows = otherSourceRows.snapshot();
        authoredVersion(workspaces.findById(firstWorkspace).orElseThrow(), "all-stores-authored", subject.account());
        var ownConversation = conversations.findOrCreateMain(firstWorkspace, subject.account());
        UUID ownOutlineCopy = conversationEntries
                .append(
                        firstWorkspace,
                        ownConversation.getId(),
                        entry(
                                ConversationEntry.Kind.TOOL_RESULT,
                                "",
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "outline",
                                        "read",
                                        PersonErasureAllStoresFixture.CANARY,
                                        false)))
                .getId();
        conversationTurns.submit(
                firstWorkspace,
                ownConversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Retained question",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var ownedTurn = claims.claimNext().orElseThrow();
        var model = LlmCatalogTestFixtures.admittedConversationConfig();
        transactions.executeWithoutResult(tx -> conversationTurns.admit(
                firstWorkspace,
                ownedTurn.getId(),
                ownedTurn.getAttempt(),
                Objects.requireNonNull(ownedTurn.getRunId()),
                ConversationTurnStarter.admission(model).toJson()));

        // A pending email to each person: the outbox holds it until it is sent or erased.
        for (Account addressed : List.of(targetAccount, otherAccount)) {
            String key = "email:erasure-test:" + UUID.randomUUID();
            jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, subject_account_id,
                  max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, 'EMAIL', ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED', '{}', ?, 1, now() + interval '1 day', now(), now(), 'PRESENT', 'NOTHING')
                """, UUID.randomUUID(), key, key, addressed.getId());
        }
        // A copy generation lane for each person: the erasure deletes only the target's.
        for (Account holder : List.of(targetAccount, otherAccount))
            jdbc.update(
                    "INSERT INTO work_copy_generation(workspace_id,copy_lane,account_id,last_generation)"
                            + " VALUES (?,?,?,2)",
                    firstWorkspace,
                    "erasure-test:" + holder.getId(),
                    holder.getId());
        // What Hephaestus said to each person after one review: the erasure deletes only the target's record.
        for (Account reader : List.of(targetAccount, otherAccount))
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "INSERT INTO review_feedback(id,workspace_id,review_id,audience,account_id,state)"
                                    + " VALUES (gen_random_uuid(),?,?,'PERSON',?,'FEEDBACK')",
                            firstWorkspace,
                            firstResult.getReviewId(),
                            reader.getId());
        PersonScope otherScope = resolver.resolve(Objects.requireNonNull(otherAccount.getId()), List.of());
        // Shared source aggregates change; compare the other person's own rows.
        PersonScope otherPrimaryScope =
                new PersonScope(otherScope.accountId(), otherScope.identities(), otherScope.userIds());
        var otherSelection = asJob(otherId, () -> registry.select(otherPrimaryScope));
        Map<String, Object> otherRows = asJob(otherId, () -> {
            Map<String, Object> rows = new TreeMap<>();
            for (var contributor : TestDataOwner.contributors(catalogs))
                rows.put(
                        contributor.store(),
                        PersonDataBundles.records(
                                contributor,
                                Objects.requireNonNull(otherSelection.get(contributor.store())),
                                otherPrimaryScope));
            return rows;
        });
        allStores.seedRoleChangeNotifications(subject.account(), Objects.requireNonNull(otherAccount.getId()));
        // A trial that read the person's work: a copy of one of their reviews, ended with its membership tried.
        UUID source = jdbc.queryForObject("""
                        SELECT r.id FROM review r WHERE r.kind='ITEM' AND EXISTS (SELECT 1 FROM result x
                         WHERE (x.review_id, x.workspace_id) = (r.id, r.workspace_id) AND x.about_account_id = ?)
                         ORDER BY r.id LIMIT 1
                        """, UUID.class, targetAccount.getId());
        UUID trial = UUID.randomUUID();
        assertThat(jdbc.update("""
                        INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(r)
                          || jsonb_build_object('id', ?::text, 'kind', 'TRIAL', 'origin', 'TRIAL', 'event_id', NULL, 'batch_id', NULL,
                                                'request_key', NULL, 'request_digest', NULL, 'requested_by_id', ?::bigint, 'status', 'COMPLETE',
                                                'stop_reason', NULL, 'report', '{"schemaVersion":1,"candidates":[]}'::jsonb))).*
                          FROM review r WHERE r.id = ?
                        """, trial.toString(), targetAccount.getId(), source))
                .isOne();
        assertThat(jdbc.update("""
                        INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                          || jsonb_build_object('review_id', ?::text))).*
                          FROM review_practice p WHERE p.review_id = ?
                        """, trial.toString(), source)).isPositive();
        assertThat(jdbc.update("""
                        INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                          || jsonb_build_object('review_id', ?::text, 'state', 'TRIED', 'job_id', NULL, 'detail', NULL))).*
                    FROM review_item m WHERE m.review_id = ?
                    """, trial.toString(), source)).isPositive();
        ReviewPeopleFixtures.author(jdbc, trial, Objects.requireNonNull(targetAccount.getId()));
        correction(
                Objects.requireNonNull(jdbc.queryForObject("""
                        SELECT v.id FROM practice_version v WHERE v.workspace_id = ? AND NOT EXISTS (
                            SELECT 1 FROM practice_version later
                            WHERE later.practice_id = v.practice_id AND later.number > v.number)
                         ORDER BY v.id LIMIT 1
                        """, Long.class, firstWorkspace)),
                Objects.requireNonNull(targetAccount.getId()));
        // The person's personal space, which only its owner can enter.
        Long personalSpace = jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES ('me--aaaaaaaaaaaaaaaa', 'Personal space',"
                        + " 'me--aaaaaaaaaaaaaaaa', 'USER', 'ACTIVE', 'PERSONAL', ?) RETURNING id",
                Long.class,
                targetAccount.getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                personalSpace,
                targetAccount.getId());
        WorkspaceTestFixtures.chooseTestBudgets(jdbc, Objects.requireNonNull(personalSpace));
        long administratorId = Objects.requireNonNull(administrator.getId());
        long targetId = Objects.requireNonNull(targetAccount.getId());
        long recoveryWorkspaceId = Objects.requireNonNull(nonceWorkspace.getId());
        UUID recoveryEntry = UUID.randomUUID();
        transactions.executeWithoutResult(status -> journal.record(
                recoveryEntry,
                PrivacyJournalKind.MEMBERSHIP_ENDED,
                Map.of("workspaceId", recoveryWorkspaceId, "accountId", targetId)));
        // An admin's request about the person: its address and browser are the admin's.
        jdbc.update(
                "INSERT INTO auth_event(id,account_id,acting_account_id,event_type,result,ip_inet,user_agent,occurred_at)"
                        + " VALUES (996099,?,?,'ACCOUNT_STATUS_CHANGED','SUCCESS','192.0.2.7'::inet,?,now())",
                targetId,
                administratorId,
                ADMIN_BROWSER);
        // An approval that the upgrade marked, without a check.
        String approved = "{\"APPROVED\":{\"checks\":[],\"evaluatedAt\":\"2026-10-01T00:01:00.000000Z\"}}";
        jdbc.update(
                "UPDATE feedback SET checks = CAST(? AS jsonb), item_tool='GITHUB' WHERE id = ?",
                approved,
                onWork.getId());
        var preview = personData.preview(administratorId, targetId, List.of());
        UUID requestId = preview.request().getId();
        PersonScope frozen =
                mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        var journal = TestDataOwner.contributors(catalogs).stream()
                .filter(store -> store.store().equals("review_step"))
                .findFirst()
                .orElseThrow();
        var jobWithOnlyPrivateCalls = targetDerived.getFirst().jobId().toString();
        transactions.executeWithoutResult(status -> {
            ownerScope.ofJob(targetId);
            var selected = journal.select(frozen).rows().stream()
                    .filter(row -> jobWithOnlyPrivateCalls.equals(row.columns().get("job_id")))
                    .toList();
            assertThat(selected).hasSize(1);
            assertThat(journal.erase(new PersonDataSelection(selected), frozen)).isOne();
            assertThat(journal.select(frozen).rows())
                    .noneMatch(
                            row -> jobWithOnlyPrivateCalls.equals(row.columns().get("job_id")));
            status.setRollbackOnly();
        });
        var export = PersonDataBundles.of(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        var outlineStores = export.path("stores");
        assertThat(outlineStores
                        .path("outline_collection")
                        .get(0)
                        .path("reader_subject")
                        .asString())
                .isEqualTo(outlineSubject);
        var comment = outlineStores.path("outline_comment").get(0);
        assertThat(comment.path("author").asString()).isEqualTo(outlineSubject);
        assertThat(comment.path("body").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
        assertThat(comment.has("resolver")).isFalse();
        var resolution = outlineStores.path("outline_comment_resolver").get(0);
        assertThat(resolution.path("resolver").asString()).isEqualTo(outlineSubject);
        assertThat(resolution.has("body")).isFalse();
        assertThat(outlineStores.path("outline_revision").get(0).path("author").asString())
                .isEqualTo(outlineSubject);
        Set<String> nonPersonalProjections = Set.of(
                "organization",
                "team",
                "team_repository_permission",
                "repository",
                "slack_monitored_channel",
                "workspace_onboarding_settings",
                // A frozen reply makes the erasure wait for Slack's delete, so this all-stores erasure holds none.
                // UnconfirmedConversationCopyErasureIntegrationTest erases a person with frozen replies.
                SlackReplyDeletion.STORE,
                // An administrator must resolve a place outside Hephaestus, so this erasure holds none.
                // FeedbackCopyLocationIntegrationTest erases a person with one.
                "feedback_copy_location");
        assertThat(counts.entrySet().stream()
                        .filter(entry -> !nonPersonalProjections.contains(entry.getKey()) && entry.getValue() == 0)
                        .map(Map.Entry::getKey)
                        .toList())
                .as("personal stores without a subject fixture")
                .isEmpty();
        assertThat(export.path("stores").propertyNames())
                .containsExactlyElementsOf(registry.stores().stream()
                        .map(PersonDataRegistry.Store::store)
                        .toList());
        // Before the runner the download serialized each store's projection directly, including empty arrays.
        // Compare every field and the order of the rows against that projection on the populated inventory.
        transactions.executeWithoutResult(status -> {
            var request = personData.previewRecords(requestId);
            for (var store : TestDataOwner.contributors(catalogs)) {
                var keys = Objects.requireNonNull(request.selections().get(store.store()));
                var expected = PersonDataBundles.records(store, keys, request.scope());
                assertThat(export.path("stores").path(store.store()).toString())
                        .as(store.store())
                        .isEqualTo(mapper.writeValueAsString(expected));
            }
        });
        assertThat(export.path("stores").path("review_target")).singleElement().satisfies(row -> {
            assertThat(row.path("person_account_id").asLong()).isEqualTo(targetId);
            assertThat(row.path("result_id").asString())
                    .isEqualTo(subject.result().toString());
            assertThat(row.propertyNames()).doesNotContain("closure", "closure_digest");
        });
        assertThat(export.path("stores").path("artifact")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("workspace_id", "id", "created_at", "expires_at");
        });
        assertThat(export.path("stores").propertyNames()).doesNotContain("run_event", "artifact_dependency");
        assertThat(export.path("stores").path("team_inherited_member"))
                .extracting(row -> row.path("native_role").asString())
                .containsExactly("DEVELOPER", "DEVELOPER");
        for (String store : List.of("organization_membership", "team_membership")) {
            assertThat(export.path("stores").path(store)).anySatisfy(row -> {
                assertThat(row.path("native_role").asString()).isEqualTo("REPORTER");
                assertThat(row.path("membership_origin").asString()).isEqualTo("INVITED");
            });
        }
        assertThat(counts.get("oauth_state_nonce")).isEqualTo(1L);
        assertThat(counts.get("client_session")).isEqualTo(1L);
        assertThat(counts.get("client_sign_in_handoff")).isEqualTo(1L);
        assertThat(counts.get("mcp_client_grant")).isEqualTo(1L);
        assertThat(export.path("stores").path("mcp_client_grant").toString())
                .doesNotContain("code_challenge", "state-credential-canary");
        assertThat(export.path("stores").path("client_sign_in_handoff").toString())
                .doesNotContain(targetSession.toString(), "code_hash", "code_challenge");

        assertThat(export.path("stores").path("product_feedback"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.propertyNames()).doesNotContain("user_agent");
                    assertThat(row.path("message").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
                    assertThat(row.path("page_path").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
                    assertThat(row.path("app_version").asString()).isEqualTo("test-release");
                });

        assertThat(counts.get("person_evidence_copy")).isEqualTo(2L);
        assertThat(export.path("stores").path("review_job"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(targetDerived.stream()
                        .flatMap(derived -> practiceResultRepository.findAllById(derived.practiceResultIds()).stream())
                        .flatMap(result ->
                                RuntimeJobTestData.jobsOf(jdbc, result.getWorkspaceId(), result.getReviewId()).stream())
                        .map(UUID::toString)
                        .toList());
        for (var row : export.path("stores").path("review_job")) {
            assertThat(row.has("capture")).isFalse();
        }
        assertThat(export.toString())
                .doesNotContain("MOUNTED-PROFILE-CANARY", "credential-canary", "unrelated-profile-canary");
        targetFolders.forEach(path -> assertThat(path).exists());
        otherFolders.forEach(path -> assertThat(path).exists());
        assertThat(counts.get("feedback")).isEqualTo(6L);
        assertThat(preview.externalDeliveries()).isEmpty();
        // Each delivered feedback has its own conversation copy and the copy in another person's conversation.
        // The feedback on the work has the copy that the fixture's thread resolution goes with.
        assertThat(export.path("stores").path("feedback_copy"))
                .filteredOn(row ->
                        row.path("feedback_id").asString().equals(onWork.getId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("state").asString()).isEqualTo("PLANNED"));
        assertThat(export.path("stores").path("feedback_copy"))
                .extracting(row -> row.path("id").asString())
                .isSorted();
        assertThat(export.path("stores").path("feedback_copy"))
                .extracting(row -> row.path("feedback_id").asString())
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                targetDerived.stream()
                                        .flatMap(derived -> Stream.of(derived.deliveredId(), derived.deliveredId())),
                                Stream.of(onWork.getId(), secondWork.getId()))
                        .map(UUID::toString)
                        .toList());
        // One of them is the earlier result that saw the same problem, and one belongs to the
        // private review that the person asked for and names nobody.
        assertThat(counts.get("result")).isEqualTo(6L);
        assertThat(export.path("stores").path("result"))
                .filteredOn(row -> !row.path("summary").asString().equals("Result title"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("summary").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
                    assertThat(row.path("about_account_id").isNull()).isTrue();
                });
        assertThat(export.path("stores").path("feedback"))
                .allSatisfy(row -> assertThat(row.path("body").toString())
                        .contains("Practice guidance for developer " + target.getId()));
        assertThat(export.path("stores").path("feedback"))
                .filteredOn(
                        row -> row.path("id").asString().equals(onWork.getId().toString()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("checks")).isEqualTo(mapper.readTree(approved));
                    assertThat(row.path("item_kind").asString()).isEqualTo(onWork.getItemKind());
                    assertThat(row.path("item_tool").asString()).isEqualTo("GITHUB");
                });
        assertThat(counts.get("result_mark")).isEqualTo(3L);
        assertThat(export.path("stores").path("result_mark"))
                .allSatisfy(row -> assertThat(row.path("reason").asString())
                        .isIn("Correction before access request", PersonErasureAllStoresFixture.CANARY));
        assertThat(counts.get("config_audit_event_membership_subject")).isEqualTo(5L);
        assertThat(counts.get("conversation")).isEqualTo(2L);
        assertThat(counts.get("conversation_entry")).isEqualTo(3L);
        // The two team workspaces, and the personal space, whose sandboxes hold the person's own copies.
        assertThat(counts.get(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isEqualTo(3L);
        assertThat(counts.get("conversation_entry_feedback_copy")).isEqualTo(2L);
        // A person export holds only the person's own data.
        assertThat(export.path("stores").path("review"))
                .filteredOn(row -> row.path("id").asString().equals(trial.toString()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("kind").asString()).isEqualTo("TRIAL");
                    assertThat(row.has("report")).isFalse();
                });
        assertThat(export.path("stores").path("trial"))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.has("report")).isFalse());
        assertThat(export.path("stores").path("llm_usage_event").findValues("calls"))
                .isNotEmpty()
                .allSatisfy(calls -> calls.forEach(
                        call -> assertThat(call.has("payer_account_id")).isFalse()));
        assertThat(export.path("stores").path("git_commit")).isNotEmpty();
        assertThat(export.path("stores").path("git_commit_authored_content"))
                .filteredOn(row -> row.path("id").asLong() == 997020L)
                .singleElement()
                .satisfies(row -> assertThat(row.path("message").isNull()).isTrue());
        assertThat(export.path("stores").path("git_commit_authored_content").toString())
                .doesNotContain(PersonErasureAllStoresFixture.OTHER_AUTHORS_MESSAGE);
        assertThat(export.path("stores").path("auth_event"))
                .filteredOn(row -> row.path("id").asLong() == 996099L)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("ip_inet").isNull()).isTrue();
                    assertThat(row.path("user_agent").isNull()).isTrue();
                });
        assertThat(export.path("stores").path("auth_event"))
                .filteredOn(row -> row.path("id").asLong() == 996011L)
                .singleElement()
                .satisfies(row ->
                        assertThat(row.path("user_agent").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY));
        assertThat(export.path("stores").toString()).doesNotContain(ADMIN_BROWSER);
        assertThreadResolutionOfAnotherDevelopersFeedbackShowsOnlyItsKeys(export, frozen, administratorId);
        assertCardCommandOfAnotherDevelopersFeedbackShowsOnlyItsKeys(export, frozen, administratorId);
        // The copies are in another person's conversation: the export names them without their words.
        assertThat(export.path("stores").path("conversation_entry_feedback_copy"))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.propertyNames())
                        .containsExactlyInAnyOrder("id", "conversation_id", "kind", "created_at"));
        assertThat(export.path("stores")
                        .path("conversation_entry_feedback_copy")
                        .toString())
                .doesNotContain(
                        "Target guidance copied into another conversation",
                        "Other reply to erased feedback",
                        "account_id",
                        "credential-canary");
        assertThat(counts.get("slack_message")).isEqualTo(2L);
        // A result copied into another member's conversation is redacted there and omitted from export.
        var erasedNotExported = Set.of(ConversationEntryRepository.COPIES_PERSON_DATA_STORE);
        counts.forEach((store, count) -> assertThat(
                        (long) export.path("stores").path(store).size())
                .as("Frozen preview/export parity for %s", store)
                .isEqualTo(erasedNotExported.contains(store) ? 0L : count));
        assertThat(export.path("stores").path("conversation_entry"))
                .allSatisfy(
                        row -> assertThat(row.path("text").asString()).isIn("Delivered guidance", "Retained question"));
        assertThat(export.path("stores").path("conversation_entry").toString())
                .doesNotContain("payload", "runtime-credential-canary");
        assertThat(export.toString())
                .doesNotContain(
                        "Unrelated conversation",
                        "Other person's shared reply",
                        "credential-canary",
                        "unrelated-profile-canary");
        assertThat(export.path("stores").path("workspace"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("slug").asString()).isEqualTo("me--aaaaaaaaaaaaaaaa"));
        personData.requestErasure(requestId, administratorId, false, false);
        assertThat(oauthNonces.tryConsume("nonce-credential-canary", targetOAuthBinding))
                .isFalse();
        assertThat(issuedTokens.findActive(targetTokenId, Instant.now())).isEmpty();
        assertThat(issuedTokens.findById(targetTokenId).orElseThrow().getRevokedReason())
                .isEqualTo(IssuedJwt.RevokedReason.ACCOUNT_DELETED);
        assertThat(removals.isRemoved(
                        target.getProviderId(), target.getNativeId().toString(), null))
                .isTrue();
        assertThat(removals.isRemoved(other.getProviderId(), other.getNativeId().toString(), null))
                .isFalse();
        for (var derived : targetDerived) {
            assertThat(conversation.refusal(derived.workspaceId(), targetAccount.getId()))
                    .contains(ConversationRefusal.PERSON_ERASED);
            assertThat(conversation.refusal(derived.workspaceId(), otherAccount.getId()))
                    .isNotEqualTo(Optional.of(ConversationRefusal.PERSON_ERASED));
        }
        for (long threadId : sharedThreads) {
            long workspaceId = Objects.requireNonNull(
                    jdbc.queryForObject("SELECT workspace_id FROM slack_thread WHERE id=?", Long.class, threadId));
            assertThat(sources.isSuppressed(workspaceId, "chat.thread", threadId))
                    .isTrue();
            assertThat(sources.isSuppressed(-1L, "chat.thread", threadId)).isFalse();
        }
        var mixed = otherDerived.getFirst();
        var ownerJdbc = PostgreSQLTestContainer.ownerJdbc();
        ownerJdbc.execute("""
                CREATE FUNCTION test_hold_provider_answer() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RETURN NULL; END $$;
                CREATE TRIGGER test_hold_provider_answer BEFORE UPDATE OF redacted_at ON conversation_entry
                   FOR EACH ROW WHEN (NEW.id='%s'::uuid AND NEW.redacted_at IS NOT NULL)
                   EXECUTE FUNCTION test_hold_provider_answer();
                """.formatted(mixed.messageId()));
        try {
            personData.run(requestId);
            assertThat(conversationEntryRepository.findById(ownOutlineCopy)).isEmpty();
            assertThat(conversationEntryRepository
                            .findById(mixed.messageId())
                            .orElseThrow()
                            .isRedacted())
                    .isFalse();
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        } finally {
            ownerJdbc.execute("DROP TRIGGER test_hold_provider_answer ON conversation_entry;"
                    + " DROP FUNCTION test_hold_provider_answer();");
        }

        personData.requestErasure(requestId, administratorId, false, false);
        // The erasure waits for no server; the server that holds the folders removes them in its next pass.
        personData.run(requestId);
        assertThat(conversationEntryRepository
                        .findById(mixed.toolResultId())
                        .orElseThrow()
                        .isRedacted())
                .isTrue();
        assertThat(conversationEntryRepository
                        .findById(mixed.messageId())
                        .orElseThrow()
                        .isRedacted())
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT requested_by_id IS NULL AND report IS NULL FROM review WHERE id=?",
                        Boolean.class,
                        trial))
                .isTrue();
        worker.removeErasedFolders();
        targetFolders.forEach(path -> assertThat(path).doesNotExist());
        otherFolders.forEach(path -> assertThat(path).exists());
        for (var derived : targetDerived) {
            assertThat(agentJobRepository.findById(derived.jobId())).isEmpty();
        }

        allStores.assertNoPersonalContentOrReferences(subject, mapper);
        assertThat(ownerJdbc.queryForList("""
                SELECT reason FROM review_target WHERE workspace_id=? AND review_id=? AND person_account_id=?
                    AND closure IS NULL AND closure_digest IS NULL AND closed_at IS NOT NULL
                """, String.class, firstWorkspace, subject.review(), otherId))
                .as("The other person's target keeps its status and loses the shared observations")
                .containsExactly("WITHHELD");
        assertThat(allStores.completeCasesOf(otherId))
                .as("another person's saved cases in both workspaces")
                .hasSize(2)
                .containsExactlyInAnyOrderElementsOf(otherCases);
        String placements = "SELECT count(*) FROM comment_placement WHERE workspace_id=? AND owner_id=?";
        for (var work : List.of(onWork, secondWork)) {
            assertThat(jdbc.queryForObject(placements, Long.class, work.getWorkspaceId(), work.getId()))
                    .isZero();
        }
        assertThat(jdbc.queryForObject(placements, Long.class, otherWork.getWorkspaceId(), otherWork.getId()))
                .isOne();
        assertThat(otherSourceRows.snapshot())
                .as("another person's GitHub, GitLab and Outline source rows")
                .isEqualTo(preservedSourceRows);
        var receipt = personData.get(requestId).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(ownerJdbc.queryForList("SELECT id FROM llm_budget WHERE workspace_id = ?", personalSpace))
                .isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, personalSpace))
                .isZero();
        assertThat(receipt.getScopeJson()).isNull();
        assertThat(receipt.getSelectionsJson()).isNull();
        Map<String, Long> completed = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        Map<String, Long> expectedReceipts = new TreeMap<>(counts);
        // Retained controls report no removal. Earlier owner steps already cleared the decision and resolver, and the
        // copies' erasure already deleted the recorded attempt inputs. A copied identity goes last, and the erasure
        // of its review item or feedback already removed it. The mentor request step's cascade already removed the
        // reply coverage. The decision about an event names no person: the stores of Work erase the links from the
        // event to its actor and requester. The fixture asks the same person to review, so deleting the reviewer
        // row also removes the requester before the requester step runs.
        for (String store : List.of(
                "review_occasion",
                "requested_reviewer_requester",
                "review_item_copied_identity",
                "feedback_copied_identity",
                "identity_restriction",
                "privacy_journal",
                "git_repository_history",
                "installation_account",
                "feedback_decision_actor",
                "product_feedback_resolver",
                "review_attempt_input",
                "review_step")) {
            expectedReceipts.put(store, 0L);
        }
        assertThat(completed)
                .as("store receipts, including the explicit retained/cascade exceptions")
                .isEqualTo(expectedReceipts);
        assertThat(jdbc.queryForObject(
                        "SELECT kind FROM privacy_journal WHERE entry_id=?", String.class, recoveryEntry))
                .isEqualTo("MEMBERSHIP_ENDED");
        // Both closures may retain only anonymised, tombstone or control rows. The store of each such row says why
        // nothing of the person is left in it. A store that needs no such exception any more must lose it.
        var resolvedAfter = resolver.resolve(targetAccount.getId(), frozen.identities());
        Map<String, Long> reselected = asJob(targetId, () -> registry.counts(registry.select(resolvedAfter)));
        var frozenAfter = asJob(targetId, () -> registry.select(frozen));
        Map<String, List<Long>> remaining = new TreeMap<>();
        for (var store : registry.stores()) {
            long resolvedRows = Objects.requireNonNull(reselected.get(store.store()));
            long frozenRows = Objects.requireNonNull(frozenAfter.get(store.store()))
                    .rows()
                    .size();
            if (resolvedRows != 0 || frozenRows != 0) remaining.put(store.store(), List.of(resolvedRows, frozenRows));
        }
        assertThat(remaining.keySet())
                .as("Rows still selected after erasure [re-resolved, frozen]: %s", remaining)
                .isEqualTo(RETAINED_AFTER_ERASURE);
        assertThat(registry.stores())
                .allSatisfy(store -> assertThat(asJob(
                                targetId,
                                () -> List.of(
                                        store.left(resolvedAfter).rows(),
                                        store.left(frozen).rows())))
                        .as("rows left in %s [re-resolved, frozen]", store.store())
                        .allSatisfy(rows -> assertThat(rows).isEmpty()));
        assertThat(accounts.findById(Objects.requireNonNull(targetAccount.getId()))
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(Account.Status.DELETED);
        assertThat(jdbc.queryForList(
                        "SELECT installation_id FROM github_installation WHERE installation_id BETWEEN 991001"
                                + " AND 991004 ORDER BY installation_id",
                        Long.class))
                .as("the target's unadopted installation goes; the adopted one and another person's stay")
                .containsExactly(991002L, 991003L, 991004L);
        assertThat(jdbc.queryForObject(
                        "SELECT decided_by_account_id IS NULL AND status = 'DECLINED' FROM github_installation"
                                + " WHERE installation_id = 991003",
                        Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT account_login IS NULL AND account_id IS NULL AND status = 'ADOPTED'"
                                + " FROM github_installation WHERE installation_id = 991002",
                        Boolean.class))
                .as("the target's adopted installation keeps only what stops a replay")
                .isTrue();
        assertThat(jdbc.queryForObject("""
            SELECT display_name='deleted-account' AND primary_email IS NULL AND primary_email_verified_at IS NULL
              AND time_zone IS NULL AND ai_choice IS NULL AND ai_choice_at IS NULL AND ai_choice_wording IS NULL
              AND NOT feedback_delivery_enabled AND NOT public_activity_visible
              AND passkey_user_handle IS NULL AND NOT passkey_protection_enabled AND NOT passkey_recovery_required
              AND first_agreement_answered_at IS NULL
            FROM account WHERE id=?
            """, Boolean.class, targetAccount.getId()))
                .isTrue();
        for (long userId : List.of(target.getId(), githubUser.getId())) {
            assertThat(jdbc.queryForObject("""
                SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                FROM "user" WHERE id=?
                """, Boolean.class, userId)).isTrue();
        }
        for (var derived : targetDerived) {
            assertThat(jdbc.queryForList(
                            "SELECT payload::text FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                            String.class,
                            derived.jobId(),
                            derived.workspaceId()))
                    .allSatisfy(payload -> assertThat(payload).isEqualTo("{}"));
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE active_request_id=?", Long.class, requestId))
                .isZero();
        for (var identity : frozen.identities()) {
            assertThat(removals.isRemoved(identity.providerId(), identity.subject(), identity.teamId()))
                    .as("suppression remains for each native identity")
                    .isTrue();
        }
        for (var derived : targetDerived) {
            assertThat(conversation.refusal(derived.workspaceId(), targetAccount.getId()))
                    .contains(ConversationRefusal.PERSON_ERASED);
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE actor_account_id=?"
                                + " AND acting_account_id IS NULL",
                        Long.class,
                        otherAccount.getId()))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE"
                                + " entity_type='WORKSPACE_ROLE' AND entity_id='ERASED' AND"
                                + " (old_value::jsonb)->>'role'='MEMBER' AND (new_value::jsonb)->>'role'='ADMIN'"
                                + " AND actor_account_id=?",
                        Long.class,
                        administrator.getId()))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE entity_type='ACTIVITY_AUTOMATION'"
                                + " AND entity_id='ERASED' AND actor_account_id=?",
                        Long.class,
                        administrator.getId()))
                .isEqualTo(2L);
        for (long threadId : sharedThreads) {
            assertThat(jdbc.queryForObject(
                            "SELECT message_count FROM slack_thread WHERE id=?", Integer.class, threadId))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject(
                            "SELECT cardinality(participant_account_ids) FROM slack_thread" + " WHERE id=?",
                            Integer.class,
                            threadId))
                    .isEqualTo(1);
        }
        for (var copy : copiedFeedback) {
            ConversationEntry erased =
                    conversationEntryRepository.findById(copy.messageId()).orElseThrow();
            assertThat(erased.isRedacted()).isTrue();
            assertThat(erased.getText()).isEmpty();
            assertThat(String.valueOf(erased.getPayload())).doesNotContain("Target guidance");
            assertThat(conversationEntryRepository
                            .findById(copy.replyId())
                            .orElseThrow()
                            .getText())
                    .isEqualTo("Other reply to erased feedback");
        }
        for (var contributor : TestDataOwner.contributors(catalogs)) {
            // Only the Hephaestus messages that copied the erased person's feedback change in another conversation.
            assertThat(withoutErasedCopies(
                            contributor.store(),
                            asJob(
                                    otherId,
                                    () -> PersonDataBundles.records(
                                            contributor,
                                            Objects.requireNonNull(otherSelection.get(contributor.store())),
                                            otherPrimaryScope)),
                            copiedFeedback,
                            otherDerived.stream()
                                    .map(DerivedConversation::messageId)
                                    .toList()))
                    .as("Another person's %s rows", contributor.store())
                    .isEqualTo(withoutErasedCopies(
                            contributor.store(),
                            otherRows.get(contributor.store()),
                            copiedFeedback,
                            otherDerived.stream()
                                    .map(DerivedConversation::messageId)
                                    .toList()));
        }
        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getCompletedJson()).isEqualTo(receipt.getCompletedJson());
    }

    @Test
    void shouldRequireExactProviderKeysInsteadOfUsingSlackActorCaches() {
        IdentityProvider scm = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://cache-gitlab.example.org"));
        IdentityProvider slack =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        User target = users.saveAndFlush(TestUserFactory.createUser(42L, "cached-person", scm));
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("cached-person"));
        membership(workspace, target);
        message(workspace, "TCACHE", "100.1", "100.1", "UCACHE", target, "Captured contribution");
        PersonIdentity gitlabKey = new PersonIdentity(Objects.requireNonNull(scm.getId()), "42", null);
        PersonIdentity slackKey = new PersonIdentity(Objects.requireNonNull(slack.getId()), "UCACHE", "TCACHE");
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
        IdentityProvider scm = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://role-gitlab.example.org"));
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
        personData.run(requestId);
        var receipt = personData.get(requestId).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipt.getAdministratorAccountId()).isEqualTo(administratorId);
        assertThat(accounts.findById(administratorId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseAffectedProofAndPreserveUnrelatedWorkWhenThePersonAppearsInCopiedEvidence(boolean linked) {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://secondary-evidence.example"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "OTHER-PROFILE-CANARY", provider));
        if (linked) accountFor(target);
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        List<DerivedConversation> affected = new ArrayList<>();
        List<UUID> copiedJobs = new ArrayList<>();
        for (int index = 0; index < 2; index++) {
            var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("secondary-" + index));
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
        var unrelatedWorkspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("secondary-keep"));
        var unrelated = seedDerivedConversation(unrelatedWorkspace, 2000L, other);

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
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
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

        assertThat(counts.get("result")).isEqualTo(2L);
        assertThat(counts.get("feedback")).isEqualTo(2L);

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
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        for (var derived : affected) {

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
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_evidence_copy WHERE" + " payload<>'{}'::jsonb", Long.class))
                .isZero();
        assertThat(agentJobRepository.findById(unrelated.jobId()).orElseThrow().getCapture())
                .isNotNull();

        assertThat(conversationEntryRepository
                        .findById(unrelated.toolResultId())
                        .orElseThrow()
                        .isRedacted())
                .isFalse();
        assertThat(users.findById(other.getId()).orElseThrow().getLogin()).isEqualTo("OTHER-PROFILE-CANARY");
        assertThat(removals.isRemoved(
                        target.getProviderId(), target.getNativeId().toString(), null))
                .isTrue();
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldDetachTheCallsOfATurnThatOpenedAfterThePreviewWhenTheErasureRuns() {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://heph-usage-erasure.example.test"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "ask-usage-erasure", provider));
        long accountId = Objects.requireNonNull(accountFor(target).getId());
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("ask-usage-erasure"));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        membership(workspace, target);
        var conversation = conversations.findOrCreateMain(workspaceId, accountId);
        conversationTurns.submit(
                workspaceId,
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "How did my review go?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        ConversationTurn turn = claims.claimNext().orElseThrow();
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
        personData.run(requestId);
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

    private void link(Account account, IdentityProvider provider, String subject, @Nullable String team) {
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(Objects.requireNonNullElse(team, ""));
        links.saveAndFlush(link);
    }

    private Account accountFor(User user) {
        var existing = links.findActiveByProviderSubject(
                user.getProviderId(), user.getNativeId().toString(), null);
        if (existing.isPresent()) return existing.get().getAccount();
        var account = accounts.saveAndFlush(new Account(user.getLogin()));
        link(
                account,
                providers.findById(user.getProviderId()).orElseThrow(),
                user.getNativeId().toString(),
                null);
        return account;
    }

    private void membership(Workspace workspace, User user) {
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountFor(user).getId()));
        memberships.saveAndFlush(membership);
    }

    private SlackThread slackThread(Workspace workspace, String team, String root, User... participants) {
        SlackThread thread = new SlackThread();
        thread.setWorkspaceId(workspace.getId());
        thread.setSlackTeamId(team);
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs(root);
        thread.setParticipantAccountIds(Arrays.stream(participants)
                .mapToLong(user -> Objects.requireNonNull(accountFor(user).getId()))
                .toArray());
        thread.setMessageCount(participants.length);
        return slackThreads.saveAndFlush(thread);
    }

    private void message(
            Workspace workspace,
            String team,
            String root,
            String timestamp,
            String nativeUser,
            User member,
            String text) {
        SlackMessage message = new SlackMessage();
        message.setWorkspaceId(workspace.getId());
        message.setSlackTeamId(team);
        message.setSlackChannelId("C1");
        message.setSlackThreadTs(root);
        message.setSlackTs(timestamp);
        message.setAuthorSlackUserId(nativeUser);
        message.setAuthorAccountId(accountFor(member).getId());
        message.setText(text);
        slackMessages.saveAndFlush(message);
    }

    private Path captureMountedEvidence(
            EvidenceFolderPersonDataCatalog worker,
            EvidenceReceipts receipts,
            EvidenceCaptures captures,
            PersonDataCopyRecorder recorder,
            DerivedConversation derived,
            User owner)
            throws Exception {
        // The fixture ends the job; its evidence is captured by a run that is still executing.
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='RUNNING',completed_at=NULL,cancellation_reason=NULL WHERE id=?",
                derived.jobId());
        var job = agentJobRepository.findById(derived.jobId()).orElseThrow();
        var files = new JobEvidenceFiles(
                new FabricLayout(evidenceRoot.toString()),
                agentJobRepository,
                Clock.systemUTC(),
                worker,
                receipts,
                captures,
                attemptInputs);
        files.beginPersonCapture(job);
        recorder.recordIdentity(new PersonCopyIdentity(
                providers
                        .findById(owner.getProviderId())
                        .orElseThrow()
                        .getType()
                        .name(),
                providers.findById(owner.getProviderId()).orElseThrow().getServerUrl(),
                owner.getNativeId().toString(),
                null));
        try (var prepared = files.prepare(
                job,
                new PreparedEvidence(
                        Map.of("context/person.json", "MOUNTED-PROFILE-CANARY".getBytes(StandardCharsets.UTF_8)), null),
                null)) {
            assertThat(prepared.filesOnDisk()).isNotEmpty();
        }
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,model,evidence_copy_id,
                  job_attempt,run_id,lease_epoch,status,asked_at,content,content_bytes)
                SELECT gen_random_uuid(),c.workspace_id,c.job_id,repeat('a',64),'AGENT','STRONG',
                  c.id,0,gen_random_uuid(),1,'RUNNING',now(),'{"answer":"STEP-PROFILE-CANARY"}',32
                FROM person_evidence_copy c WHERE c.job_id=?
                """, job.getId());
        return evidenceRoot
                .resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
    }

    private record DerivedConversation(
            List<UUID> practiceResultIds,
            UUID preparedId,
            UUID deliveredId,
            UUID messageId,
            UUID toolResultId,
            UUID jobId,
            long workspaceId) {}

    private record ConversationFeedbackCopy(UUID messageId, UUID replyId) {}

    /** The export of another person's rows without the Hephaestus messages that the erasure redacts. */
    private static @Nullable Object withoutErasedCopies(
            String store, @Nullable Object rows, List<ConversationFeedbackCopy> copies, List<UUID> derivedAnswers) {
        if (!store.equals("conversation_entry") || !(rows instanceof List<?> list)) return rows;
        var copiedIds = Stream.concat(copies.stream().map(ConversationFeedbackCopy::messageId), derivedAnswers.stream())
                .map(UUID::toString)
                .collect(Collectors.toSet());
        return list.stream()
                .filter(row -> !(row instanceof JsonNode node
                        && copiedIds.contains(node.path("id").asString())))
                .toList();
    }

    /**
     * A Hephaestus message in another person's conversation that carries the target's delivered feedback through a
     * conversation copy, and that person's reply to it. The claim path cannot write such a copy; the store still
     * redacts it, because the feedback ledger names the message.
     */
    private ConversationFeedbackCopy seedFeedbackCopy(DerivedConversation target, DerivedConversation other) {
        ConversationEntry otherAnswer =
                conversationEntryRepository.findById(other.messageId()).orElseThrow();
        ConversationEntry copied = conversationEntries.append(
                otherAnswer.getWorkspaceId(),
                otherAnswer.getConversationId(),
                entry(
                        ConversationEntry.Kind.ANSWER,
                        "Target guidance copied into another conversation",
                        piAnswer("Target guidance copied into another conversation")));
        ConversationEntry reply = conversationEntries.append(
                otherAnswer.getWorkspaceId(),
                otherAnswer.getConversationId(),
                entry(ConversationEntry.Kind.USER, "Other reply to erased feedback", null));
        UUID copyId = FeedbackIds.copy(target.deliveredId(), FeedbackCopyKind.CHAT_TURN, 1);
        feedbackCopyRepository.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .workspaceId(target.workspaceId())
                .feedbackId(target.deliveredId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .position(1)
                .state(FeedbackCopyState.POSTED)
                .writeStartedAt(Instant.now())
                .conversationEntryId(copied.getId())
                .postedAt(Instant.now())
                .createdAt(Instant.now())
                .build());
        return new ConversationFeedbackCopy(copied.getId(), reply.getId());
    }

    private static ConversationEntryDraft entry(ConversationEntry.Kind kind, String text, @Nullable JsonNode payload) {
        return new ConversationEntryDraft(kind, ConversationEntry.Surface.APP, text, payload, null, null, null);
    }

    /** Hephaestus's answer as the end of its turn stores it, with a tool call whose arguments hold a credential. */
    private JsonNode piAnswer(String text) {
        return ConversationLedgerFixtures.toolCall(
                ConversationLedgerFixtures.piId(),
                "context-call",
                "fetch_context",
                mapper.createObjectNode().put("authorization", "credential-canary " + text));
    }

    private void recordMixedContext(DerivedConversation derived) {
        long workspaceId = derived.workspaceId();
        var answer = conversationEntryRepository.findById(derived.messageId()).orElseThrow();
        var submitted = conversationTurns.submit(
                workspaceId,
                answer.getConversationId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Load context",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var turn = claims.claimNext().orElseThrow();
        assertThat(turn.getId()).isEqualTo(submitted.turn().getId());
        UUID runId = Objects.requireNonNull(turn.getRunId());
        // A turn from before documents were bound to their basis: it names only the instance and team it could read.
        jdbc.update(
                "UPDATE conversation_turn SET outline_context = CAST(? AS jsonb) WHERE id = ?",
                "[{\"origin\":\"https://unrelated-outline.example.test\",\"team\":\"other-team\"}]",
                turn.getId());
        conversationTurns.end(
                workspaceId,
                turn.getId(),
                turn.getAttempt(),
                runId,
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(), null));
        assertThat(jdbc.update(
                        "UPDATE conversation_entry SET turn_id=? WHERE workspace_id=? AND id IN (?,?)",
                        turn.getId(),
                        workspaceId,
                        derived.toolResultId(),
                        derived.messageId()))
                .isEqualTo(2);
    }

    private Conversation conversationOf(Workspace workspace, User owner) {
        return conversations.findOrCreateMain(
                workspace.getId(), Objects.requireNonNull(accountFor(owner).getId()));
    }

    /** A tool result in the owner's conversation that read data without recording whose. */
    private UUID seedToolResult(Workspace workspace, User owner) {
        return seedToolResult(workspace, owner, "fetch_context");
    }

    private UUID seedToolResult(Workspace workspace, User owner, String tool) {
        return conversationEntries
                .append(
                        workspace.getId(),
                        conversationOf(workspace, owner).getId(),
                        entry(
                                ConversationEntry.Kind.TOOL_RESULT,
                                "runtime-credential-canary unrelated-profile-canary",
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "context-call",
                                        tool,
                                        "runtime-credential-canary unrelated-profile-canary",
                                        false)))
                .getId();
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

    private DerivedConversation seedDerivedConversation(Workspace workspace, long threadId, User owner) {
        return seedDerivedConversation(workspace, threadId, owner, false);
    }

    private DerivedConversation seedDerivedConversation(
            Workspace workspace, long threadId, User owner, boolean withProblem) {
        UUID toolResult = seedToolResult(workspace, owner);
        ConversationEntry message = conversationEntries.append(
                workspace.getId(),
                conversationOf(workspace, owner).getId(),
                entry(ConversationEntry.Kind.ANSWER, "Delivered guidance", piAnswer("Delivered guidance")));

        var work = modelFixtures.work(
                workspace, "conv-practice-" + workspace.getId() + "-" + owner.getId(), "chat.thread", threadId);
        var job = work.job();
        job.setCapture(mapper.valueToTree(Map.of(
                "sourcePath",
                "context/conversation.json",
                "author",
                owner.getNativeId().toString(),
                "privateCredential",
                "credential-canary",
                "sourceText",
                "unrelated-profile-canary")));
        ReviewJobFixtures.storedReport(job, mapper.valueToTree(Map.of("sourceText", "unrelated-profile-canary")));
        agentJobRepository.save(job);
        var first = withProblem
                ? modelFixtures.resultWithProblem(
                        work,
                        Objects.requireNonNull(accountFor(owner).getId()),
                        "Result title",
                        PersonErasureAllStoresFixture.CANARY)
                : modelFixtures.result(
                        work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        var second = modelFixtures.result(
                work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        List<UUID> practiceResultIds = List.of(first.getId(), second.getId());
        var prepared = modelFixtures.feedback(
                first,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Practice guidance for developer " + owner.getId());
        var delivered = modelFixtures.feedback(
                second,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Practice guidance for developer " + owner.getId());
        UUID copyId = FeedbackIds.copy(delivered.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        feedbackCopyRepository.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .workspaceId(workspace.getId())
                .feedbackId(delivered.getId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .state(FeedbackCopyState.POSTED)
                .writeStartedAt(Instant.now())
                .conversationEntryId(message.getId())
                .postedAt(Instant.now())
                .createdAt(Instant.now())
                .build());
        return new DerivedConversation(
                practiceResultIds,
                prepared.getId(),
                delivered.getId(),
                message.getId(),
                toolResult,
                job.getId(),
                workspace.getId());
    }

    /** The person's own command exports whole; a command on another developer's feedback names only its keys. */
    private void assertCardCommandOfAnotherDevelopersFeedbackShowsOnlyItsKeys(
            JsonNode export, PersonScope frozen, long otherAccount) {
        var commands = export.path("stores").path("card_command");
        assertThat(commands)
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.has("command")).isTrue());
        var first = commands.get(0);
        var key = new PersonDataSelection.RowKey(Map.of(
                "operation_id",
                first.path("operation_id").asString(),
                "workspace_id",
                first.path("workspace_id").asString()));
        var store = TestDataOwner.contributors(catalogs).stream()
                .filter(candidate -> candidate.store().equals("card_command"))
                .findFirst()
                .orElseThrow();
        var rolledBack = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        rolledBack.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            ownerScope.ofJob(Objects.requireNonNull(frozen.accountId()));
            assertThat(jdbc.update(
                            "UPDATE feedback SET person_account_id=? WHERE id=? AND workspace_id=?",
                            otherAccount,
                            UUID.fromString(first.path("feedback_id").asString()),
                            first.path("workspace_id").asLong()))
                    .isOne();
            assertThat(PersonDataBundles.records(store, new PersonDataSelection(List.of(key)), frozen))
                    .singleElement()
                    .satisfies(row ->
                            assertThat(row.propertyNames()).containsExactlyInAnyOrder("operation_id", "workspace_id"));
        });
    }

    /**
     * The person's thread resolution exports in full. The same resolution, once its feedback is another developer's,
     * exports its keys alone. The change rolls back.
     */
    private void assertThreadResolutionOfAnotherDevelopersFeedbackShowsOnlyItsKeys(
            JsonNode export, PersonScope frozen, long otherAccount) {
        var resolutions = export.path("stores").path("feedback_thread_resolution");
        assertThat(resolutions)
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.has("thread_ref")).isTrue());
        var first = resolutions.get(0);
        var key = new PersonDataSelection.RowKey(Map.of(
                "id",
                first.path("id").asString(),
                "workspace_id",
                first.path("workspace_id").asString()));
        var store = TestDataOwner.contributors(catalogs).stream()
                .filter(candidate -> candidate.store().equals("feedback_thread_resolution"))
                .findFirst()
                .orElseThrow();
        var rolledBack = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        rolledBack.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update(
                    "UPDATE feedback f SET person_account_id=? FROM feedback_copy c, feedback_thread_resolution r"
                            + " WHERE r.id=? AND c.id=r.copy_id AND f.id=c.feedback_id AND f.workspace_id=c.workspace_id",
                    otherAccount,
                    UUID.fromString(first.path("id").asString()));
            assertThat(PersonDataBundles.records(store, new PersonDataSelection(List.of(key)), frozen))
                    .singleElement()
                    .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        });
    }
}
