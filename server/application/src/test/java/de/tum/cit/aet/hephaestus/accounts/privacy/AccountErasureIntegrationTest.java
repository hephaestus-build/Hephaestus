package de.tum.cit.aet.hephaestus.accounts.privacy;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.OAuthStateNonceStore;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.InstallationData;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.privacy.scm.ScmRestrictedIdentitySweep;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceNamespaceReservation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.ExternalCopiesFoundOnResume;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataErasureHold;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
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
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class AccountErasureIntegrationTest extends BaseIntegrationTest implements EmptyConversationHistory {
    @Autowired
    private ExportRunner exportRunner;

    @Autowired
    private RuntimeClient runtime;

    private static final String ADMIN_BROWSER = "admin-browser-agent";

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private WorkspaceNamespaceReservation namespaceReservations;

    @Autowired
    private WorkspaceSlugService workspaceSlugs;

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
    private CheckMarkRepository checkMarks;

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
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ItemIndexService itemIndex;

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
    private ProviderUserRepository users;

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
    private CheckRepository practiceCheckRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackCopyRepository feedbackCopyRepository;

    @Autowired
    private TransactionTemplate transactions;

    /** The stores that the personal-data map keeps rows in after an erasure. */
    static final Set<String> RETAINED_AFTER_ERASURE =
            Set.of("account", "provider_user", "identity_restriction", "privacy_journal", "slack_thread");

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
    void shouldDetachPersonalCallsBeforeDeletingTheAccount() {
        assertThat(registry.stores())
                .extracting(PersonDataRegistry.Store::store)
                .containsSubsequence("llm_usage_event", "account");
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
        admin.setOrganizationAdmin(true);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long developer = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Feedback recipient")).getId());
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://withdrawal-erasure.example.test"));
        users.saveAndFlush(TestUserFactory.createUser(42L, "erasure-subject", provider));
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("withdrawal-erasure"));
        var affected = modelFixtures.work(workspace, "affected", "github.pull_request", 71L);
        var kept = modelFixtures.work(workspace, "kept", "github.pull_request", 72L);
        String withdrawnWords = "Feedback withdrawn before erasure.";
        String keptWords = "Unrelated feedback for the same recipient.";
        var affectedCheck = modelFixtures.checkWithProblem(affected, developer, "Affected check", "Affected problem");
        modelFixtures.copied(
                affectedCheck, new PersonCopyIdentity("GITLAB", Objects.requireNonNull(provider.getId()), "42", null));
        var withdrawn = modelFixtures.feedback(
                affectedCheck, FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, withdrawnWords);
        var keptCheck = modelFixtures.checkWithProblem(kept, developer, "Unrelated check", "Unrelated problem");
        modelFixtures.feedback(keptCheck, FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, keptWords);
        String affectedReceipt = receipt(affectedCheck, developer);
        String keptReceipt = receipt(keptCheck, developer);
        // The account export has receipts of feedback, and never its words.
        assertThat(freshAccountExport(developer))
                .contains(affectedReceipt, keptReceipt)
                .doesNotContain(withdrawnWords, keptWords);

        fixtureRows.update("""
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
        assertThat(freshAccountExport(developer)).contains(keptReceipt).doesNotContain(withdrawnWords, keptWords);

        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(feedbackRepository.findByIdAndWorkspaceId(withdrawn.getId(), withdrawn.getWorkspaceId()))
                .isEmpty();
        assertThat(freshAccountExport(developer))
                .contains(keptReceipt)
                .doesNotContain(withdrawnWords, keptWords, affectedReceipt);
    }

    /** Stores that the finding of the check reached the person in private, and returns the id that the export gives. */
    private String receipt(ReviewCheck check, long account) {
        String source =
                " FROM finding f JOIN review_check c ON c.id=f.check_id AND c.workspace_id=f.workspace_id WHERE c.id=?";
        return OrganizationJobs.workspace(check.getWorkspaceId()).call(() -> {
            fixtureRows.update(
                    "INSERT INTO item_news_head(item_id,workspace_id,n,revision) VALUES (?,?,1,'A') ON CONFLICT DO NOTHING",
                    check.getItemId(),
                    check.getWorkspaceId());
            fixtureRows.update("""
                    INSERT INTO feedback_plan_problem(item_id,workspace_id,problem_id,state,version,revision,personal,
                        serious,places,names)
                    SELECT c.item_id,c.workspace_id,f.problem_id,'OPEN',1,'A',true,false,'{}','{}'
                    """ + source, check.getId());
            fixtureRows.update("""
                    INSERT INTO feedback_plan(item_id,workspace_id,problem_id,finding_id,person,account_id,place,state,
                        receipt,delivered_at,owes,took_back,unsure,elsewhere)
                    SELECT c.item_id,c.workspace_id,f.problem_id,f.id,CAST(? AS text),?,'PRIVATE','SAID','receipt',now(),
                        false,false,false,false
                    """ + source, Long.toString(account), account, check.getId());
            return Objects.requireNonNull(
                    fixtureRows.queryForObject("SELECT f.id::text" + source, String.class, check.getId()));
        });
    }

    private PersonRequest pauseAfterStore(UUID requestId, String store) {
        var shipping = mock(PrivacyJournalShipping.class);
        when(shipping.erasurePending(requestId))
                .thenAnswer(ignored -> fixtureSql.read(rows -> Boolean.TRUE.equals(rows.queryForObject(
                        "SELECT jsonb_exists(completed_json::jsonb, ?) FROM person_data_request WHERE id=?",
                        Boolean.class,
                        store,
                        requestId))));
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
        administrator.setOrganizationAdmin(true);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long personId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person")).getId());
        var id = personData.preview(adminId, personId, List.of()).request().getId();
        personData.requestErasure(id, adminId, false, false);
        pauseAfterStore(id, registry.stores().getFirst().store());

        assertThat(fixtureRows.update("UPDATE account SET organization_admin=false WHERE id=?", adminId))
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
        administrator.setOrganizationAdmin(true);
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
                replyDeletions,
                mock(TextErasure.class));
        return PersonDataService.class.cast(
                beans.getAutowireCapableBeanFactory().initializeBean(service, "personDataWithPausedJournal"));
    }

    /** A person-data job binds the account and the exact identities of the selection. */
    private <T> T asPerson(PersonScope person, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofPerson(person.accountId(), person.identities());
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
        administrator.setOrganizationAdmin(true);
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

        var portable = mapper.readTree(freshAccountExport(erased));
        assertThat(portable.path("schemaVersion").asString()).isEqualTo("3.0");
        assertThat(portable.toString()).contains("OIDC").doesNotContain("Same subject at another issuer");
        PersonDataParity.sameFile(portable, asJob(erased, () -> exportRunner.render(new Current(erased), null)));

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
    void shouldUnlinkOnlyTheDisabledFigmaIdentityAcrossWorkspaces(@Autowired LinkedIntegrationRows linkedRows) {
        var provider = figmaProvider();
        var member = accounts.saveAndFlush(new Account("Member"));
        var other = accounts.saveAndFlush(new Account("Other member"));
        long identity = link(member, provider, "figma-42", null);
        long kept = link(other, provider, "figma-43", null);
        var removed = new PersonErasureAllStoresFixture(fixtureRows);
        var preserved = new PersonErasureAllStoresFixture(fixtureRows);
        for (String slug : List.of("first-design", "second-design")) {
            var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(slug));
            var file = preserved.seedFigma(workspace.getId(), Objects.requireNonNull(provider.getId()), "figma-43");
            removed.seedFigmaReader(file, identity, "figma-42");
            preserved.seedFigmaReader(file, kept, "figma-43");
        }
        assertThat(removed.snapshot())
                .hasSize(4)
                .allSatisfy(rows -> assertThat(rows).hasSize(1));
        var before = preserved.snapshot();
        assertThat(before).hasSize(6).allSatisfy(rows -> assertThat(rows).hasSize(1));
        transactions.executeWithoutResult(status -> {
            ownerScope.ofJob(Objects.requireNonNull(member.getId()));
            var link = links.findById(identity).orElseThrow();
            link.setDisabledAt(Instant.now());
            links.saveAndFlush(link);
            linkedRows.delete(identity);
            linkedRows.delete(identity);
        });
        assertThat(removed.snapshot()).allSatisfy(rows -> assertThat(rows).isEmpty());
        assertThat(preserved.snapshot()).isEqualTo(before);
    }

    @Test
    void shouldEraseOnlyTheRequestedFigmaIdentity() {
        var admin = new Account("Erasure administrator");
        admin.setOrganizationAdmin(true);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var provider = figmaProvider();
        var author = accounts.saveAndFlush(new Account("Member"));
        var reader = accounts.saveAndFlush(new Account("Other member"));
        long erased = Objects.requireNonNull(author.getId());
        long kept = Objects.requireNonNull(reader.getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("figma-erasure"));
        var authored = new PersonErasureAllStoresFixture(fixtureRows);
        var other = new PersonErasureAllStoresFixture(fixtureRows);
        var file = authored.seedFigma(workspace.getId(), Objects.requireNonNull(provider.getId()), "figma-42");
        authored.seedFigmaReader(file, link(author, provider, "figma-42", null), "figma-42");
        other.seedFigmaReader(file, link(reader, provider, "figma-43", null), "figma-43");
        var preserved = other.snapshot();
        assertThat(preserved).hasSize(2).allSatisfy(rows -> assertThat(rows).hasSize(1));

        var request = personData.preview(operator, erased, List.of()).request().getId();
        var export = personDataSteps.previewFile(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), request);
        assertFigmaExport(export.path("stores"), "figma-42");
        personData.requestErasure(request, operator, true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(links.findByAccount_Id(erased)).isEmpty();
        assertThat(removals.isRemoved(Objects.requireNonNull(provider.getId()), "figma-42", null))
                .isTrue();
        assertThat(links.findByAccount_Id(kept))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("figma-43");
        authored.assertNoPersonalContentOrReferences(erased, mapper);
        assertThat(other.snapshot()).isEqualTo(preserved);
    }

    private IdentityProvider figmaProvider() {
        return providers
                .findByTypeAndServerUrl(IdentityProviderType.FIGMA, "https://www.figma.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.FIGMA, "https://www.figma.com")));
    }

    private static void assertFigmaExport(JsonNode stores, String figmaSubject) {
        var authorRecord = stores.path("figma_file_author").get(0);
        assertThat(authorRecord.path("version_author_subject").asString()).isEqualTo(figmaSubject);
        assertThat(authorRecord.path("version").asString()).isEqualTo("native-version");
        assertThat(stores.path("figma.member_grant").get(0).propertyNames())
                .containsExactlyInAnyOrder("workspace_id", "connection_id");
        assertThat(stores.path("figma.file_access").get(0).propertyNames())
                .containsExactlyInAnyOrder("workspace_id", "connection_id", "item_id", "expires_at");
        assertThat(stores.path("figma.file_access").size()).isOne();
        assertThat(stores.path("figma.member_grant").size()).isOne();
    }

    private long linkedAccount(String name, IdentityProvider issuer, String subject) {
        var account = accounts.saveAndFlush(new Account(name));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(issuer.getId()));
        identity.setProviderUserKey(subject);
        links.saveAndFlush(identity);
        return Objects.requireNonNull(account.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseOnlyTheFrozenSlackTeamWhenAnOldSelectionContinuesOrResumes(boolean resume) {
        var admin = new Account("Slack erasure operator");
        admin.setOrganizationAdmin(true);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var slack = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        var identity = new PersonIdentity(Objects.requireNonNull(slack.getId()), "U1", "TA");
        long workspace = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-choices"))
                .getId();
        var ended = ConnectionFixtures.slack(workspace, new SlackConfig("TA", null, null));
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        var current = ConnectionFixtures.slack(workspace, new SlackConfig("TB", null, null));
        ConnectionFixtures.reachState(current, ConnectionState.ACTIVE);
        connections.saveAndFlush(current);
        fixtureRows.update("""
                INSERT INTO slack.participant_consent(workspace_id,slack_team_id,slack_user_id,ingestion_opted_out,decided_at)
                VALUES (?,'TA','U1',true,'2026-01-01T00:00:00Z'), (?,'TB','U1',true,'2026-02-01T00:00:00Z')
                """, workspace, workspace);

        var request = personData.preview(operator, null, List.of(identity)).request();
        var id = request.getId();
        String store = "slack_participant_consent";
        var old = mapper.readValue("""
                {"rows":[{"columns":{"workspace_id":"%d","slack_user_id":"U1"}}]}
                """.formatted(workspace), PersonDataSelection.class);
        var consent = TestDataOwner.contributors(catalogs).stream()
                .map(personDataSteps::of)
                .filter(contributor -> contributor.store().equals(store))
                .findFirst()
                .orElseThrow();
        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        var other = new PersonScope(null, List.of(new PersonIdentity(identity.serverId(), "U1", "TB")), List.of());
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
        fixtureRows.update("UPDATE person_data_request SET selections_json=? WHERE id=?", frozen.toString(), id);
        if (resume) {
            fixtureRows.update("""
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
        assertThat(fixtureRows.queryForMap("""
                SELECT slack_team_id, ingestion_opted_out FROM slack.participant_consent
                WHERE workspace_id=? AND slack_user_id='U1'
                """, workspace))
                .containsEntry("slack_team_id", "TB")
                .containsEntry("ingestion_opted_out", true);
        assertThat(PersonDataBundles.records(consent, old, scope)).isEmpty();
    }

    @Test
    void shouldContinueAnErasureBetweenSlackMessagesAndThePersonalGrant() {
        var admin = new Account("Slack erasure operator");
        admin.setOrganizationAdmin(true);
        long operator = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Slack member")).getId());
        long workspace = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-erasure"))
                .getId();
        long connection = Objects.requireNonNull(connections
                .saveAndFlush(ConnectionFixtures.slack(workspace, new SlackConfig("T1", null, null)))
                .getId());
        long message = fixtureSql.read(rows -> {
            rows.update(
                    "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                    workspace,
                    person);
            long messageId = Objects.requireNonNull(rows.queryForObject("""
                INSERT INTO slack.message (workspace_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                VALUES (?,'T1','C1','1795680000.000001',?,'Own message') RETURNING id
                """, Long.class, workspace, person));
            WorkspaceTestFixtures.inWorkspace(
                    rows,
                    workspace,
                    bound -> assertThat(bound.update("""
                INSERT INTO slack.direct_message_grant
                    (workspace_id,account_id,connection_id,slack_user_id,granted_at)
                VALUES (?,?,?,'UTARGET',now())
                """, workspace, person, connection))
                            .isOne());

            return messageId;
        });
        var id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);
        var paused = pauseAfterStore(id, "slack_message");
        var done = PersonDataStoreReceipt.read(mapper, paused.getCompletedJson());
        assertThat(done).doesNotContainKeys("slack_thread", "slack_direct_message_grant");
        var receipt = Objects.requireNonNull(done.get("slack_message"));
        assertThat(receipt.count()).isOne();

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
        assertThat(Objects.requireNonNull(receipts.get("slack_direct_message_grant"))
                        .count())
                .isOne();
        fixtureSql.write(db -> {
            WorkspaceTestFixtures.inWorkspace(
                    db,
                    workspace,
                    rows -> assertThat(rows.queryForObject(
                                    "SELECT count(*) FROM slack.direct_message_grant WHERE workspace_id=? AND account_id=?",
                                    Long.class,
                                    workspace,
                                    person))
                            .isZero());
            assertThat(db.queryForObject(
                            "SELECT count(*) FROM slack.message WHERE workspace_id=? AND id=?",
                            Long.class,
                            workspace,
                            message))
                    .isZero();
        });
    }

    @Test
    void shouldCompleteAnErasureAdmittedBeforeALiveStoreWasAdded() {
        var admin = new Account("Rolling upgrade erasure operator");
        admin.setOrganizationAdmin(true);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        long subject = Objects.requireNonNull(accounts.saveAndFlush(new Account("Subject of an in-flight erasure"))
                .getId());
        var preview = personData.preview(adminId, subject, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, adminId, true, false);

        // An older replica had the same scope and admission hold, with no keys of these stores in its inventory.
        var oldSelection =
                mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
        oldSelection.remove("check_mark");
        fixtureRows.update("UPDATE person_data_request SET selections_json=? WHERE id=?", oldSelection.toString(), id);

        personData.run(id);
        assertThat(personData.get(id).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldKeepTheErasurePreviewValidAfterReplayRetentionDeletesTheRow() {
        Account administrator = new Account("Replay erasure administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person with a replay")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("replayed-retention"));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        String delivery = inboxArrival(workspace.getId(), IntegrationKind.GITHUB, provider, "owner", "{}");
        fixtureRows.update(
                "UPDATE provider_event SET replayed_by=?,state='DONE',ended_at=clock_timestamp()-interval '4 days'"
                        + " WHERE delivery_key=?",
                person,
                delivery);
        var preview = personData.preview(administratorId, person, List.of());
        providerEvents.deleteEnded(
                Instant.now().minus(3, ChronoUnit.DAYS), Instant.now().minus(30, ChronoUnit.DAYS));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, delivery))
                .isZero();
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        personData.run(preview.request().getId());
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void eraseArrivals(IntegrationKind kind, boolean resume) {
        var administrator = new Account("Inbox erasure administrator");
        administrator.setOrganizationAdmin(true);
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
        var otherServer = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.valueOf(kind.name()), "https://another-source.example.test"));
        String frozen = inboxArrival(first.getId(), kind, provider, "T1", body);
        String foreign = inboxArrival(second.getId(), kind, otherServer, "T1", body);
        String anotherTeam =
                inboxArrival(second.getId(), kind, provider, "T2", IntegrationKind.SLACK.equals(kind) ? body : "{}");
        var preview = personData.preview(
                administratorId,
                null,
                List.of(new PersonIdentity(
                        Objects.requireNonNull(provider.getId()),
                        subject,
                        IntegrationKind.SLACK.equals(kind) ? "T1" : null)));
        UUID request = preview.request().getId();
        String beforeAdmission = inboxArrival(second.getId(), kind, provider, "T1", body);
        personData.requestErasure(request, administratorId, true, false);
        String afterAdmission = inboxArrival(first.getId(), kind, provider, "T1", body);
        List<String> erasedDeliveries = new ArrayList<>(List.of(frozen, beforeAdmission, afterAdmission));
        if (resume) {
            // The inbox step committed, then a later store failed. Recovery must run the live predicate again.
            fixtureRows.update(
                    "DELETE FROM provider_event WHERE delivery_key IN (?,?,?)",
                    frozen,
                    beforeAdmission,
                    afterAdmission);
            String completed = mapper.writeValueAsString(
                    Map.of("provider_event", new PersonDataStoreReceipt(3, Instant.now(), administratorId)));
            fixtureRows.update(
                    "UPDATE person_data_request SET"
                            + " state='FAILED',failure_code='STORE_ERASURE_FAILED',completed_json=? WHERE id=?",
                    completed,
                    request);
            erasedDeliveries.add(inboxArrival(second.getId(), kind, provider, "T1", body));
            personData.requestErasure(request, administratorId, true, false);
        }
        personData.run(request);
        var erasedRequest = personData.get(request).request();
        assertThat(erasedRequest.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataReceiptCounts.of(mapper, erasedRequest.getCompletedJson())
                        .get("provider_event"))
                .isEqualTo(resume ? 4L : 3L);
        for (String erased : erasedDeliveries) {
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, erased))
                    .isZero();
        }
        for (String kept : List.of(foreign, anotherTeam)) {
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE delivery_key=?", Long.class, kept))
                    .isEqualTo(1);
        }
    }

    private String inboxArrival(
            long workspace, IntegrationKind kind, IdentityProvider server, String team, String body) {
        String delivery = UUID.randomUUID().toString();
        String provider = kind.name().toLowerCase(Locale.ROOT);
        providerEvents.store(List.of(new InboxArrivals.Arrival(
                workspace,
                kind,
                provider + "." + team + ".channel.message",
                delivery,
                false,
                ProviderEvents.from(Objects.requireNonNull(server.getId()), server.getServerUrl()),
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
        var work = modelFixtures.work(workspace, "self-erasure-practice", "github.pull_request", 42L);
        var check = modelFixtures.check(work, accountId, "Personal check");
        var feedback = modelFixtures.feedback(
                check, FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, "Personal feedback");
        personData.eraseForAccount(accountId);
        var tombstone = accounts.findById(accountId).orElseThrow();
        assertThat(tombstone.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getAiChoice()).isNull();
        assertThat(tombstone.getAiChoiceWording()).isNull();
        assertThat(tombstone.getAiChoiceAt()).isNull();
        assertThat(tombstone.isFeedbackDeliveryEnabled()).isFalse();
        assertThat(practiceCheckRepository.findById(check.getId())).isEmpty();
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
        administrator.setOrganizationAdmin(true);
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
        fixtureRows.update("UPDATE workspace SET status='PURGED' WHERE slug='personal-install'");
        // The slug that the login names, which an earlier slug of the workspace was.
        fixtureRows.update(
                "INSERT INTO workspace_slug_reservation(slug) VALUES ('target-login') ON CONFLICT DO NOTHING");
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
        String exportBucket = AuthRateLimitFilter.accountKey(RateLimit.EXPORT, Long.toString(targetId));
        assertThat(exportBucket).as("the filter names the organization first").startsWith("org:");
        long started = learningVersion(workspace, "started-by-target", targetId, otherId);
        long saved = learningVersion(workspace, "saved-by-target", otherId, targetId);
        long notTheirs = learningVersion(workspace, "not-theirs", otherId, otherId);
        List<String> targetBuckets = List.of(exportBucket, "host-pairing-code:acct:" + targetId);
        List<String> keptBuckets = List.of(
                AuthRateLimitFilter.accountKey(RateLimit.EXPORT, Long.toString(otherId)),
                AuthRateLimitFilter.accountKey(RateLimit.EXPORT, targetId + "0"),
                AuthRateLimitFilter.accountKey(RateLimit.EXPORT, "1" + targetId),
                "review-request:ip:192.0.2.7");
        for (String bucket :
                Stream.concat(targetBuckets.stream(), keptBuckets.stream()).toList())
            fixtureRows.update(
                    "INSERT INTO auth_rate_limit_bucket(id, state, expires_at) VALUES (?, ?, ?)",
                    bucket,
                    new byte[] {1},
                    Long.MAX_VALUE);

        var preview = personData.preview(administratorId, targetId, List.of());
        UUID requestId = preview.request().getId();
        var export = personDataSteps.previewFile(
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
        assertThat(export.path("stores").path("learning_entry_version"))
                .as("who else worked on the text is not the person's data")
                .allSatisfy(row -> assertThat(row.propertyNames()).doesNotContain("created_by_id", "updated_by_id"))
                .extracting(row -> row.path("id").asLong())
                .containsExactlyInAnyOrder(started, saved);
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
        assertThat(fixtureRows.queryForObject(author, Long.class, authored)).isNull();
        assertThat(fixtureRows.queryForObject(author, Long.class, otherAuthored))
                .isEqualTo(otherId);
        assertThat(decisions.queryForList(
                        "SELECT admin_id FROM workflow_decision WHERE workspace_id=? AND workflow_key='privacy' ORDER BY revision",
                        Long.class,
                        workspace.getId()))
                .containsExactly(null, otherId, null);
        assertThat(learningAuthors(started)).containsExactly(null, otherId);
        assertThat(learningAuthors(saved)).containsExactly(otherId, null);
        assertThat(learningAuthors(notTheirs)).containsExactly(otherId, otherId);
        assertThat(publication(corrected))
                .as("the publication stays without the person")
                .containsExactly(null, "SAME", "Published by " + targetId, Long.toString(authored));
        assertThat(publication(afterThePreview))
                .as("a publication after the preview loses the person too")
                .containsExactly(null, "SAME", "Published by " + targetId, Long.toString(corrected));
        assertThat(publication(otherCorrected))
                .containsExactly(
                        Long.toString(otherId), "SAME", "Published by " + otherId, Long.toString(otherAuthored));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM practice p JOIN practice_version v ON v.id=p.current_version_id"
                                + " WHERE v.id=? AND v.definition IS NOT NULL",
                        Long.class,
                        authored))
                .as("the shared practice keeps its definition")
                .isOne();
        assertThat(fixtureRows.queryForList("SELECT id FROM auth_rate_limit_bucket", String.class))
                .doesNotContainAnyElementsOf(targetBuckets)
                .containsAll(keptBuckets);
        var erased = fixtureRows.queryForMap(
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
        assertThat(fixtureRows.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
                .doesNotContain("personal-install", "target-login")
                .contains(
                        namespaceReservations.slugToken("personal-install"),
                        namespaceReservations.slugToken("target-login"),
                        erasedSlug);
        assertThat(workspaceSlugs.isAvailable("personal-install"))
                .as("the erased slug stays reserved")
                .isFalse();
        assertThat(fixtureRows.queryForObject(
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
        administrator.setOrganizationAdmin(true);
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
        purgeIdle(workspaceLifecycle, "stopped-kept");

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
        administrator.setOrganizationAdmin(true);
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
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, lookalike));
        String chosen = "erased-" + workspaceId + "-x";
        fixtureRows.update(
                "UPDATE workspace SET slug=?, account_login=?, display_name='Erased workspace', status='PURGED'"
                        + " WHERE id=?",
                chosen,
                chosen,
                workspaceId);
        fixtureRows.update("UPDATE connection SET display_name=? WHERE id=?", chosen, lookalike);
        long unnamed = installation("unnamed-connection", chosen, AccountType.USER);
        fixtureRows.update("UPDATE connection SET display_name=NULL WHERE id=?", unnamed);
        fixtureRows.update(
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
            var workspace = fixtureRows.queryForMap(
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
        administrator.setOrganizationAdmin(true);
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
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = loginFormat.formatted(workspaceId);
        fixtureRows.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        fixtureRows.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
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
        var erased = fixtureRows.queryForMap(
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
        administrator.setOrganizationAdmin(true);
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
        fixtureRows.update("INSERT INTO workspace_slug_reservation(slug) VALUES ('owned-name') ON CONFLICT DO NOTHING");
        installation("owned-name-install", "Owned-Name", AccountType.USER);
        fixtureRows.update("UPDATE workspace SET status='PURGED' WHERE slug='owned-name-install'");
        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();

        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(fixtureRows.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, other))
                .isEqualTo("owned-name");
        assertThat(fixtureRows.queryForList("SELECT slug FROM workspace_slug_reservation", String.class))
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
        administrator.setOrganizationAdmin(true);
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

    private Map<String, @Nullable Object> namespace(long connection) {
        return fixtureRows.queryForMap(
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

        purgeIdle(workspaceLifecycle, "purged-later-install");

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

    @Test
    void shouldRefuseAPersonalInstallationDuringErasure() {
        long connection = erasableInstallation(4948L, "installed-meanwhile", "installed-first");
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        runStoppingAtTheAccountStep(requestId, erasedAccount);
        assertCannotConnect(connection, 4948L, "installed-meanwhile");
        eraseAndComplete(requestId);
    }

    @Test
    void shouldRefuseAPersonalInstallationAfterErasure() {
        long connection = erasableInstallation(4949L, "installed-later", "installed-before");
        eraseAndComplete(previewErasure());
        assertCannotConnect(connection, 4949L, "installed-later");
    }

    private void assertCannotConnect(long connection, long nativeId, String login) {
        var verified = new VerifiedInstallation(new InstallationData(
                900_000L + nativeId, nativeId, login, GitHubAccountType.USER, null, List.of(), null));
        long workspaceId =
                ((Number) Objects.requireNonNull(namespace(connection).get("id"))).longValue();
        assertThatThrownBy(() ->
                        transactions.execute(status -> installationBinding.connect(verified, workspaceId, () -> {
                            throw new AssertionError("an erased account reached connection storage");
                        })))
                .isInstanceOf(ConnectRefusedException.class)
                .hasMessage("This GitHub account cannot connect.");
    }

    /** A login is free after a rename, so another person can have the login that an erased person had. */
    @Test
    void shouldKeepTheLoginOfAnotherPersonWhoTookTheLoginOfAnErasedPerson() {
        erasableInstallation(4950L, "taken-over", "taken-over-before");
        eraseAndComplete(previewErasure());

        long connection = installation("other-installation", "taken-over", AccountType.USER);
        fixtureRows.update(
                "UPDATE connection SET root_native_id = 4951, root_type = 'USER',root_path = 'taken-over' WHERE id = ?",
                connection);
        purgeIdle(workspaceLifecycle, String.valueOf(namespace(connection).get("slug")));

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
        assertThat(fixtureRows.queryForObject(settings, String.class, connection))
                .contains("4747");
        if (purgedFirst) purgeIdle(workspaceLifecycle, slug);
        UUID requestId = previewErasure();
        var export = personDataSteps.previewFile(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("account_id").asString()).isEqualTo("4747"));

        eraseAndComplete(requestId);
        if (!purgedFirst) purgeIdle(workspaceLifecycle, slug);

        assertThat(namespace(connection)).containsEntry("erased", true);
        assertThat(fixtureRows.queryForObject(settings, String.class, connection))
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
        fixtureRows.update(
                "UPDATE workspace SET account_login='former-login' WHERE id=(SELECT workspace_id FROM connection WHERE id=?)",
                connection);
        fixtureRows.update("UPDATE provider_user SET login='RENAMED_'||id WHERE native_number=4545");
        UUID requestId = previewErasure();
        var export = personDataSteps.previewFile(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.path("stores").path("installation_account"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("id").asLong()).isEqualTo(connection));

        eraseAndComplete(requestId);
        purgeIdle(workspaceLifecycle, "renamed-token-install");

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
        fixtureRows.update(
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
        var export = personDataSteps.previewFile(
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
        fixtureRows.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", before);
        long workspaceId = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, before));
        var again = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(4444L, null));
        again.setDisplayName("installed-again");
        long after = Objects.requireNonNull(connections.saveAndFlush(again).getId());

        purgeIdle(workspaceLifecycle, "installed-again-install");

        assertThat(fixtureRows.queryForList(
                        "SELECT display_name FROM connection WHERE id IN (?, ?)", String.class, before, after))
                .containsExactly("Erased connection", "Erased connection");
    }

    @Test
    void shouldExportTheAccountIdBesideAConnectionThatThisVersionCannotRead() {
        long connection = erasableInstallation(4646L, "token-beside", "token-beside-install");
        Connection token = connections.findById(connection).orElseThrow();
        token.setConfig(new GitHubPatConfig(null, 4646L));
        connections.saveAndFlush(token);
        fixtureRows.update(
                "INSERT INTO connection(workspace_id, kind, credentials_associated_data, state, config)"
                        + " SELECT workspace_id, 'RETIRED', 'unreadable', 'ACTIVE', '{\"mode\":\"RETIRED\"}'"
                        + " FROM connection WHERE id=?",
                connection);

        try {
            var export = personDataSteps.previewFile(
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
            ConnectionFixtures.deleteUnreadable(fixtureRows, token.getWorkspaceId());
        }
    }

    /** #6172: a row key names the workspace too, so a connection deleted before the step still marks it. */
    @Test
    void shouldLeaveTheWorkspaceOfAConnectionDeletedBeforeTheStepToItsPurge() {
        long connection = erasableInstallation(4949L, "deleted-connection", "deleted-connection-install");
        long workspaceId = Objects.requireNonNull(
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        fixtureRows.update("DELETE FROM connection WHERE id=?", connection);

        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        purgeIdle(workspaceLifecycle, "deleted-connection-install");

        assertThat(fixtureRows.queryForMap(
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
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        fixtureRows.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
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

        purgeIdle(workspaceLifecycle, "kept-namespace");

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
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        UUID requestId = previewErasure();
        personData.requestErasure(requestId, erasingAdministrator, false, false);
        ErasureFixtures.pastTheOpenWrites(fixtureRows, requestId);
        var purge = HeldTransaction.holdIn(transactions, jdbc, () -> {
            fixtureRows.queryForObject("SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, workspaceId);
            fixtureRows.update("UPDATE workspace SET status='PURGED' WHERE id=?", workspaceId);
        });
        var pass = CompletableFuture.runAsync(OrganizationJobs.capture(() -> personData.run(requestId)));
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
        administrator.setOrganizationAdmin(true);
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
                fixtureRows.queryForObject("SELECT workspace_id FROM connection WHERE id=?", Long.class, connection));
        String login = loginFormat.formatted(workspaceId);
        fixtureRows.update("UPDATE workspace SET account_login=?, status='PURGED' WHERE id=?", login, workspaceId);
        fixtureRows.update("UPDATE connection SET display_name=? WHERE id=?", login, connection);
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
                CREATE TRIGGER test_stop_user_step BEFORE UPDATE ON provider_user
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
                    fixtureRows.queryForObject("SELECT slug FROM workspace WHERE id=?", String.class, workspaceId));
            added = installation("own-name-added-" + suffix, login, AccountType.USER);
            fixtureRows.update(
                    "UPDATE workspace w SET status='PURGED' FROM connection c WHERE c.workspace_id=w.id AND c.id=?",
                    added);
            personData.requestErasure(requestId, administratorId, false, false);
        } finally {
            ownerJdbc.execute(
                    "DROP TRIGGER test_stop_user_step ON provider_user; DROP FUNCTION test_stop_user_step();");
        }
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var addedNamespace = fixtureRows.queryForMap(
                "SELECT w.id, w.account_login FROM connection c JOIN workspace w ON w.id=c.workspace_id WHERE c.id=?",
                added);
        assertThat(addedNamespace.get("account_login"))
                .as("the Resume added the second workspace, and its pass erased it")
                .isEqualTo("erased-" + addedNamespace.get("id"));
        var erased = fixtureRows.queryForMap(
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
        assertThat(fixtureRows.queryForObject(
                        "SELECT display_name FROM connection WHERE id=?", String.class, connection))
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

    /** A published text, so the erasure also shows that only its people change. */
    private long learningVersion(Workspace workspace, String key, long createdBy, long updatedBy) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        Long entry = owner.queryForObject(
                "INSERT INTO learning_entry(workspace_id,kind,key) VALUES (?,'PRACTICE',?) RETURNING id",
                Long.class,
                workspace.getId(),
                key);
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO learning_entry_version(workspace_id,learning_entry_id,number,name,summary,page,created_by_id,"
                        + "updated_by_id,published_at) VALUES (?,?,1,'Small changes','Why','How',?,?,now()) RETURNING id",
                Long.class,
                workspace.getId(),
                entry,
                createdBy,
                updatedBy));
    }

    private List<@Nullable Long> learningAuthors(long version) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        "SELECT created_by_id,updated_by_id FROM learning_entry_version WHERE id=?",
                        (row, _) -> Arrays.<@Nullable Long>asList(
                                row.getObject("created_by_id", Long.class), row.getObject("updated_by_id", Long.class)),
                        version)
                .getFirst();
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
        var kind = new ItemKind("github.pull_request");
        WorkFixtures.active(workspace.getId(), kind);
        var definition = DefinitionTestFixtures.withCommentAtPlace(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(kind, slug, "Check the authored practice.", null),
                        new ReviewOn(List.of(), Map.of())),
                false);
        var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), slug, PracticeKind.of(kind), definition, null, 0, accountId));
        return Objects.requireNonNull(practice.getCurrentVersion().getId());
    }

    @Test
    void shouldEraseNotMetResultsAndTheirProblemsWithoutTouchingAnotherPersonsCheck() {
        Account administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long targetId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Target")).getId());
        long otherId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Other")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("privacy-not-met"));
        var targetWork = modelFixtures.work(workspace, "not-met-erased", "github.pull_request", 42L);
        var targetCheck =
                modelFixtures.checkWithProblem(targetWork, targetId, "Result title", "erasure-profile-canary");
        var otherWork = modelFixtures.work(workspace, "not-met-retained", "github.pull_request", 84L);
        var otherCheck = modelFixtures.checkWithProblem(otherWork, otherId, "Result title", "preserved-profile-canary");

        UUID requestId = personData
                .preview(administratorId, targetId, List.of())
                .request()
                .getId();
        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);

        var receipt = personData.get(requestId).request();
        Long remainingChecks = fixtureRows.queryForObject(
                "SELECT count(*) FROM review_check WHERE id=?", Long.class, targetCheck.getId());
        Long remainingProblems = fixtureRows.queryForObject(
                "SELECT count(*) FROM problem WHERE about_account_id=?", Long.class, targetId);
        assertThat(receipt.getState())
                .as(
                        "erasure failure: %s; check rows=%s; problem rows=%s",
                        receipt.getFailureCode(), remainingChecks, remainingProblems)
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(remainingChecks).isZero();
        assertThat(remainingProblems).isZero();
        Map<String, Long> erased = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        assertThat(erased).containsEntry("review_check", 1L).containsEntry("problem", 1L);
        for (String proof : List.of("finding", "evidence"))
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM " + proof + " WHERE check_id=?", Long.class, targetCheck.getId()))
                    .isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM review_check WHERE id=?", Long.class, otherCheck.getId()))
                .isOne();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM problem p JOIN finding s ON s.problem_id=p.id WHERE s.check_id=?",
                        Long.class,
                        otherCheck.getId()))
                .isOne();
    }

    @Test
    void shouldRedactAnErasedAdministratorFromMarksAndDecisionsOnAnotherPersonsWorkAndKeepTheHistory() {
        Account operator = new Account("Operator");
        operator.setOrganizationAdmin(true);
        long operatorId = Objects.requireNonNull(accounts.saveAndFlush(operator).getId());
        long deciderId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Decider")).getId());
        long developerId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Developer")).getId());
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("decision-history"));
        var check = modelFixtures.check(
                modelFixtures.work(workspace, "decided-practice", "github.pull_request", 71L),
                developerId,
                "Developer check");
        var feedback = modelFixtures.feedback(
                check, FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, "Developer feedback");
        UUID mark = UUID.randomUUID();
        fixtureRows.update("""
            INSERT INTO check_mark(id, workspace_id, check_id, kind, reason, created_by_id, created_at,
                removed_by_id, removed_at, removal_reason)
            VALUES (?, ?, ?, 'INCORRECT', 'Marked by the developer', ?, now() - interval '1 hour', ?, now(),
                'Decider removal words')
            """, mark, check.getWorkspaceId(), check.getId(), developerId, deciderId);
        UUID decision = UUID.randomUUID();
        fixtureRows.update("""
            INSERT INTO feedback_decision(id, workspace_id, feedback_id, action, actor_account_id, reason, note,
                content_digest)
            VALUES (?, ?, ?, 'WITHDRAW', ?, 'Decider reason words', 'Decider note words', ?)
            """, decision, check.getWorkspaceId(), feedback.getId(), deciderId, "a".repeat(64));

        var preview = personData.preview(operatorId, deciderId, List.of());
        UUID requestId = preview.request().getId();
        personData.requestErasure(requestId, operatorId, false, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(fixtureRows.queryForMap(
                        "SELECT removed_by_id, removal_reason, removed_at IS NOT NULL AS removed, created_by_id"
                                + " FROM check_mark WHERE id=?",
                        mark))
                .containsEntry("removed_by_id", null)
                .containsEntry("removal_reason", "Erased administrator text")
                .containsEntry("removed", true)
                .containsEntry("created_by_id", developerId);
        assertThat(fixtureRows.queryForMap(
                        "SELECT actor_account_id, reason, note, action, content_digest FROM feedback_decision"
                                + " WHERE id=?",
                        decision))
                .containsEntry("actor_account_id", null)
                .containsEntry("reason", "Erased administrator text")
                .containsEntry("note", null)
                .containsEntry("action", "WITHDRAW")
                .containsEntry("content_digest", "a".repeat(64));
        assertThatThrownBy(
                        () -> fixtureRows.update("UPDATE feedback_decision SET action='RESTORE' WHERE id=?", decision))
                .as("a history row still refuses an edit that is not the privacy redaction")
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() ->
                        fixtureRows.update("UPDATE feedback_decision SET reason='Other words' WHERE id=?", decision))
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() ->
                        fixtureRows.update("UPDATE feedback_decision SET note='Other words' WHERE id=?", decision))
                .hasMessageContaining("feedback history is append-only");
        assertThatThrownBy(() -> fixtureRows.update(
                        "UPDATE feedback_decision SET note=NULL, decided_at=now() - interval '1 day' WHERE id=?",
                        decision))
                .as("a redaction cannot change another column")
                .hasMessageContaining("feedback history is append-only");
    }

    @Test
    void shouldPreserveUnconfirmedCopyCustodyUntilExternalRemovalIsConfirmed() {
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        fixtureRows.update("UPDATE feedback SET state='UNCONFIRMED' WHERE id=?", fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
        assertThat(preview.externalDeliveries())
                .contains(new ExternalDelivery(
                        fixture.workspaceId(), "https://privacy-gitlab.example.com/team/repo/-/merge_requests/19"));
        assertThatThrownBy(() ->
                        personData.requestErasure(preview.request().getId(), fixture.administratorId(), false, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("un-deliver runbook");
        assertThat(fixtureRows.queryForObject(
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
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        fixtureRows.update(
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
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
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
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        fixtureRows.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);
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
        long repository = Objects.requireNonNull(fixtureRows.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,
                  html_url,visibility)
                VALUES (6793,?,'repo','team/admitted-as-stopped',false,false,false,'https://example.com/repo',
                  'PUBLIC') RETURNING id
                """, Long.class, fixture.serverId()));
        UUID request = personData
                .preview(fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)))
                .request()
                .getId();
        var sync = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update(
                        "INSERT INTO github.repository_collaborator(repository_id,user_id,permission)"
                                + " SELECT ?,id,'WRITE' FROM provider_user WHERE server_id=? AND native_number=42",
                        repository,
                        fixture.serverId()));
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
        assertThat(fixtureRows.queryForObject(
                        "SELECT (completed_json::jsonb)->'github.repository_collaborator'->>'count' FROM person_data_request"
                                + " WHERE id=?",
                        String.class,
                        request))
                .as("the request's own receipt counts the late row")
                .isEqualTo("1");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM github.repository_collaborator WHERE repository_id=?",
                        Long.class,
                        repository))
                .isZero();
    }

    /** An earlier release recorded no confirmed copies, so the administrator confirms a listed copy once more. */
    @Test
    void shouldAskOnceMoreForTheCopiesOfARequestThatAnEarlierReleaseAdmitted() {
        var fixture = plannedCopyFixture();
        post(fixture);
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
        UUID request = preview.request().getId();
        personData.requestErasure(request, fixture.administratorId(), true, false);
        fixtureRows.update("UPDATE person_data_request SET listed_copies_json=NULL WHERE id=?", request);

        personData.run(request);

        assertStoppedForThePostedCopy(fixture, request);
        personData.requestErasure(request, fixture.administratorId(), true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void stopAtTheLimit(UUID request) {
        fixtureRows.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='OPEN_WRITES_NOT_ENDED' WHERE id=?",
                request);
    }

    private UUID admitWithAPlannedCopy(ExternalInspectionFixture fixture) {
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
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
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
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
    void shouldHoldTheSelectedFeedbackAndRevokeCredentialsWhenErasureFinishes() {
        var fixture = externalInspectionFixture("https://privacy-gitlab.example.com/team/repo/-/merge_requests/19");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='POSTED',posted_at=CURRENT_TIMESTAMP,external_ref='note-99' WHERE"
                                + " owner_id=?",
                        fixture.feedbackId());
        var preview = personData.preview(
                fixture.administratorId(), null, List.of(new PersonIdentity(fixture.serverId(), "42", null)));
        personData.requestErasure(preview.request().getId(), fixture.administratorId(), true, false);
        assertThat(removals.held(Removals.Held.FEEDBACK, Set.of(fixture.feedbackId())))
                .containsExactly(fixture.feedbackId());
        personData.run(preview.request().getId());
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(removals.held(Removals.Held.FEEDBACK, Set.of(fixture.feedbackId())))
                .isEmpty();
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
        administrator.setOrganizationAdmin(true);
        administrator = accounts.saveAndFlush(administrator);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("external-inspection"));
        var work =
                modelFixtures.work(workspace, "external-inspection-" + workspace.getId(), "github.pull_request", 42L);
        var check = modelFixtures.check(
                work, Objects.requireNonNull(accountFor(target).getId()), "Inspection check");
        var feedback =
                modelFixtures.feedback(check, FeedbackDestination.ON_WORK, FeedbackState.READY, "Prepared feedback");
        fixtureRows.update("""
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
                feedback.getId());
    }

    private record ExternalInspectionFixture(long administratorId, long serverId, long workspaceId, UUID feedbackId) {}

    /** An erasure admitted by the release before repository readers existed froze no selection for their store. */
    @Test
    void shouldCompleteAnErasureAdmittedBeforeRepositoryReadersHadAStore() {
        var administrator = new Account("Reader store transition administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(accounts.saveAndFlush(new Account("Person admitted before readers"))
                .getId());
        var preview = personData.preview(administratorId, person, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, administratorId, true, false);
        fixtureRows.update(
                "UPDATE person_data_request SET selections_json=(CAST(selections_json AS jsonb)"
                        + " - 'github.repository_access' - 'gitlab.project_access')::text WHERE id=?",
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
        administrator.setOrganizationAdmin(true);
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
            fixtureRows.update("""
                INSERT INTO client_session(id,account_id,client_kind,client_id,session_expires_at,auth_time,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','privacy-client',CURRENT_TIMESTAMP+INTERVAL '1 hour',
                    CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, entry.getKey(), entry.getValue().getId());
            fixtureRows.update("""
                INSERT INTO client_sign_in_handoff(code_hash,account_id,client_kind,client_id,redirect_uri,
                    code_challenge,session_expires_at,auth_time,expires_at,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','privacy-client','https://client.example.test/callback',
                    'pkce-credential-canary',CURRENT_TIMESTAMP+INTERVAL '1 hour',CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP+INTERVAL '60 seconds',CURRENT_TIMESTAMP)
                """, entry.getKey().toString(), entry.getValue().getId());
            fixtureRows.update(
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
        ProviderUser target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", scm));
        ProviderUser other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", scm));
        link(targetAccount, scm, "42", null);
        link(otherAccount, scm, "84", null);
        List<DerivedConversation> targetDerived = new ArrayList<>();
        List<DerivedConversation> otherDerived = new ArrayList<>();
        List<SlackThread> sharedThreads = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String team = "T" + index;
            Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("privacy-" + index));
            var reader = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, null, null));
            ConnectionFixtures.reachState(reader, ConnectionState.ACTIVE);
            long connection = connections.saveAndFlush(reader).getId();
            link(targetAccount, slack, "UTARGET", team);
            link(otherAccount, slack, "UOTHER", team);
            membership(workspace, target);
            membership(workspace, other);
            fixtureRows.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        acting_account_id,entity_type,entity_id,action,changed_keys)
                    VALUES (CURRENT_TIMESTAMP,?,'IMPERSONATED',?,?,'WORKSPACE_VISIBILITY',?,'UPDATED',ARRAY['visibility'])
                    """,
                    workspace.getId(),
                    otherAccount.getId(),
                    targetAccount.getId(),
                    workspace.getId().toString());
            fixtureRows.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        entity_type,entity_id,action,changed_keys,old_value,new_value)
                    VALUES (CURRENT_TIMESTAMP,?,'USER',?,'WORKSPACE_ROLE',?,'UPDATED',ARRAY['role'],
                        '{"role":"MEMBER","hidden":false}'::jsonb,'{"role":"ADMIN","hidden":false}'::jsonb)
                    """,
                    workspace.getId(),
                    administrator.getId(),
                    Objects.requireNonNull(targetAccount.getId()).toString());
            fixtureRows.update(
                    """
                    INSERT INTO config_audit_event(occurred_at,workspace_id,actor_kind,actor_account_id,
                        entity_type,entity_id,action,changed_keys)
                    VALUES (CURRENT_TIMESTAMP,?,'USER',?,'ACTIVITY_AUTOMATION',?,'UPDATED',ARRAY['treatAsAutomation'])
                    """,
                    workspace.getId(),
                    administrator.getId(),
                    Objects.requireNonNull(target.getId()).toString());
            new SlackThreadTestSupport(fixtureRows, connection).seedChannel(workspace.getId(), team, "C1", "PENDING");
            SlackThread shared = slackThread(workspace, connection, team, "100.1", target, other);
            sharedThreads.add(shared);
            message(workspace, connection, team, "100.1", "100.1", "UTARGET", target, "Target's collected work");
            message(workspace, connection, team, "100.1", "200.1", "UOTHER", other, "Other person's shared reply");
            SlackThread unrelated = slackThread(workspace, connection, team, "300.1", other);
            message(workspace, connection, team, "300.1", "300.1", "UOTHER", other, "Unrelated conversation");
            targetDerived.add(seedDerivedConversation(
                    workspace,
                    new ItemRef(workspace.getId(), shared.getItemId(), ThreadEvents.THREAD, connection),
                    target,
                    index == 1));
            otherDerived.add(seedDerivedConversation(
                    workspace,
                    new ItemRef(workspace.getId(), unrelated.getItemId(), ThreadEvents.THREAD, connection),
                    other,
                    false));
        }
        Stream.concat(targetDerived.stream(), otherDerived.stream()).forEach(derived -> {});

        for (var derived : targetDerived) {
            var check = practiceCheckRepository
                    .findById(derived.practiceCheckIds().getFirst())
                    .orElseThrow();
            checkMarks.saveAndFlush(CheckMark.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(check.getWorkspaceId())
                    .checkId(check.getId())
                    .createdById(Objects.requireNonNull(administrator.getId()))
                    .reason("Correction before access request")
                    .createdAt(Instant.now())
                    .build());
        }
        var allStores = new PersonErasureAllStoresFixture(fixtureRows);
        allStoresFixture = allStores;
        var firstDerived = targetDerived.getFirst();
        long firstWorkspace = firstDerived.workspaceId();
        var firstCheck = practiceCheckRepository
                .findById(firstDerived.practiceCheckIds().getFirst())
                .orElseThrow();
        var onWork = modelFixtures.feedback(
                firstCheck,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + target.getId());
        var subject = new PersonErasureAllStoresFixture.Subject(
                Objects.requireNonNull(targetAccount.getId()),
                target.getId(),
                Objects.requireNonNull(scm.getId()),
                firstWorkspace,
                firstCheck.getReviewId(),
                firstDerived.jobId(),
                firstCheck.getId(),
                onWork.getId());
        long otherId = Objects.requireNonNull(otherAccount.getId());
        var selected = OrganizationJobs.workspace(firstWorkspace);
        selected.run(() -> {
            allStores.seed(subject, itemIndex);
            allStores.seedRuntime(subject, otherId);
        });
        UUID disputedCheck = allStores.seedDisputedCheck(subject);
        var author = new PersonIdentity(
                Objects.requireNonNull(other.getServerId()), other.getNativeId().toString(), null);
        var otherCases = targetDerived.stream()
                .map(derived -> allStores.seedCaseOf(otherId, derived.workspaceId(), author, mapper))
                .toList();
        var secondWork = modelFixtures.feedback(
                practiceCheckRepository
                        .findById(targetDerived.getLast().practiceCheckIds().getFirst())
                        .orElseThrow(),
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + target.getId());
        var otherWork = modelFixtures.feedback(
                practiceCheckRepository
                        .findById(otherDerived.getLast().practiceCheckIds().getFirst())
                        .orElseThrow(),
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                "Practice guidance for developer " + other.getId());
        for (var work : List.of(secondWork, otherWork)) {
            fixtureRows.update("""
                WITH stored AS (
                  INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position)
                  VALUES (gen_random_uuid(),?,?, 'SUMMARY',0) RETURNING id,workspace_id,feedback_id
                )
                INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state)
                SELECT id,workspace_id,feedback_id,'PRESENT','NOTHING','PLANNED' FROM stored
                """, work.getWorkspaceId(), work.getId());
        }
        long githubConnection = WorkspaceTestFixtures.sourceId(firstWorkspace);
        long groupConnection = Objects.requireNonNull(connections
                .saveAndFlush(new Connection(
                        firstWorkspace, IntegrationKind.GITLAB, new GitLabConfig(scm.getServerUrl(), 997000L, null)))
                .getId());
        selected.run(() -> allStores.seedGitLab(
                target.getId(), Objects.requireNonNull(scm.getId()), 997000L, firstWorkspace, groupConnection));
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var githubUser = users.saveAndFlush(TestUserFactory.createUser(4242L, "target-github", github));
        link(targetAccount, github, "4242", null);
        allStores.seedGitHub(githubUser.getId(), Objects.requireNonNull(github.getId()), 998000L);
        selected.run(() -> {
            allStores.seedProviderEvent(
                    firstWorkspace,
                    Objects.requireNonNull(github.getId()),
                    4242L,
                    PersonErasureAllStoresFixture.CANARY);
            allStores.seedGitHubReader(
                    firstWorkspace, githubConnection, Objects.requireNonNull(github.getId()), 4242L, 998500L);
            allStores.seedGitLabReader(
                    firstWorkspace, groupConnection, Objects.requireNonNull(scm.getId()), 42L, 997500L);
        });
        installation("all-stores-personal", "target-github", AccountType.USER);
        var figma = providers
                .findByTypeAndServerUrl(IdentityProviderType.FIGMA, "https://www.figma.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.FIGMA, "https://www.figma.com")));
        String figmaSubject = "figma-42";
        long figmaIdentity = link(targetAccount, figma, figmaSubject, null);
        var figmaFile = allStores.seedFigma(firstWorkspace, Objects.requireNonNull(figma.getId()), figmaSubject);
        allStores.seedFigmaReader(figmaFile, figmaIdentity, figmaSubject);
        var outline = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OUTLINE, "https://privacy-outline.example.test"));
        String outlineSubject = "00000000-0000-4000-8000-000000000042";
        long outlineIdentity = link(targetAccount, outline, outlineSubject, "privacy-team");
        var outlineConnection = ConnectionFixtures.outline(firstWorkspace, outline.getServerUrl(), "privacy-team");
        ConnectionFixtures.reachState(outlineConnection, ConnectionState.ACTIVE);
        connections.saveAndFlush(outlineConnection);
        long outlineItem = allStores.seedOutline(
                firstWorkspace,
                Objects.requireNonNull(outlineConnection.getId()),
                outlineSubject,
                outlineIdentity,
                999000L);
        var otherSourceRows = new PersonErasureAllStoresFixture(fixtureRows, 995100L);
        otherSourceRows.seedFigmaReader(figmaFile, link(otherAccount, figma, "figma-84", null), "figma-84");
        selected.run(() -> otherSourceRows.seedGitLab(
                other.getId(), Objects.requireNonNull(scm.getId()), 997400L, firstWorkspace, groupConnection));
        var otherGitHub = users.saveAndFlush(TestUserFactory.createUser(8484L, "other-github", github));
        link(otherAccount, github, "8484", null);
        otherSourceRows.seedGitHub(otherGitHub.getId(), Objects.requireNonNull(github.getId()), 998100L);
        selected.run(() -> {
            otherSourceRows.seedProviderEvent(
                    firstWorkspace, Objects.requireNonNull(github.getId()), 8484L, "other-github");
            otherSourceRows.seedGitHubReader(
                    firstWorkspace, githubConnection, Objects.requireNonNull(github.getId()), 8484L, 998600L);
            otherSourceRows.seedGitLabReader(
                    firstWorkspace, groupConnection, Objects.requireNonNull(scm.getId()), 84L, 997600L);
        });
        String otherOutlineSubject = "00000000-0000-4000-8000-000000000084";
        long otherOutlineIdentity = link(otherAccount, outline, otherOutlineSubject, "privacy-team");
        otherSourceRows.seedOutline(
                firstWorkspace,
                Objects.requireNonNull(outlineConnection.getId()),
                otherOutlineSubject,
                otherOutlineIdentity,
                999100L);
        var preservedSourceRows = selected.call(otherSourceRows::snapshot);
        allStores.restrictAuthor(subject);
        authoredVersion(workspaces.findById(firstWorkspace).orElseThrow(), "all-stores-authored", subject.account());

        // A pending email to each person: the outbox holds it until it is sent or erased.
        for (Account addressed : List.of(targetAccount, otherAccount)) {
            String key = "email:erasure-test:" + UUID.randomUUID();
            fixtureRows.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, subject_account_id,
                  max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, 'EMAIL', ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED', '{}', ?, 1, now() + interval '1 day', now(), now(), 'PRESENT', 'NOTHING')
                """, UUID.randomUUID(), key, key, addressed.getId());
        }
        // A copy generation lane for each person: the erasure deletes only the target's.
        for (Account holder : List.of(targetAccount, otherAccount))
            fixtureRows.update(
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
                            firstCheck.getReviewId(),
                            reader.getId());
        PersonScope otherScope = resolver.resolve(Objects.requireNonNull(otherAccount.getId()), List.of());
        // Shared source aggregates change; compare the other person's own rows.
        PersonScope otherPrimaryScope =
                new PersonScope(otherScope.accountId(), otherScope.identities(), otherScope.userIds());
        var otherSelection = asPerson(otherPrimaryScope, () -> registry.select(otherPrimaryScope));
        Map<String, Object> otherRows = asPerson(otherPrimaryScope, () -> {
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
        UUID source = fixtureRows.queryForObject("""
                        SELECT r.id FROM review r WHERE r.kind='ITEM' AND EXISTS (SELECT 1 FROM review_check x
                         WHERE (x.review_id, x.workspace_id) = (r.id, r.workspace_id) AND x.about_account_id = ?)
                         ORDER BY r.id LIMIT 1
                        """, UUID.class, targetAccount.getId());
        UUID trial = UUID.randomUUID();
        assertThat(fixtureRows.update("""
                        INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(r)
                          || jsonb_build_object('id', ?::text, 'kind', 'TRIAL', 'origin', 'TRIAL', 'event_id', NULL, 'batch_id', NULL,
                                                'request_key', NULL, 'request_digest', NULL, 'requested_by_id', ?::bigint, 'status', 'COMPLETE',
                                                'stop_reason', NULL, 'report', '{"schemaVersion":1,"candidates":[]}'::jsonb))).*
                          FROM review r WHERE r.id = ?
                        """, trial.toString(), targetAccount.getId(), source))
                .isOne();
        assertThat(fixtureRows.update("""
                        INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                          || jsonb_build_object('review_id', ?::text))).*
                          FROM review_practice p WHERE p.review_id = ?
                        """, trial.toString(), source)).isPositive();
        assertThat(fixtureRows.update("""
                        INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                          || jsonb_build_object('review_id', ?::text, 'state', 'TRIED', 'job_id', NULL, 'detail', NULL))).*
                    FROM review_item m WHERE m.review_id = ?
                    """, trial.toString(), source)).isPositive();
        ReviewPeopleFixtures.author(fixtureRows, trial, Objects.requireNonNull(targetAccount.getId()));
        correction(
                Objects.requireNonNull(fixtureRows.queryForObject("""
                        SELECT v.id FROM practice_version v WHERE v.workspace_id = ? AND NOT EXISTS (
                            SELECT 1 FROM practice_version later
                            WHERE later.practice_id = v.practice_id AND later.number > v.number)
                         ORDER BY v.id LIMIT 1
                        """, Long.class, firstWorkspace)),
                Objects.requireNonNull(targetAccount.getId()));
        // The person's personal space, which only its owner can enter.
        Long personalSpace = fixtureRows.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES ('me--aaaaaaaaaaaaaaaa', 'Personal space',"
                        + " 'me--aaaaaaaaaaaaaaaa', 'USER', 'ACTIVE', 'PERSONAL', ?) RETURNING id",
                Long.class,
                targetAccount.getId());
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                personalSpace,
                targetAccount.getId());
        WorkspaceTestFixtures.chooseTestBudgets(fixtureRows, Objects.requireNonNull(personalSpace));
        long administratorId = Objects.requireNonNull(administrator.getId());
        long targetId = Objects.requireNonNull(targetAccount.getId());
        long recoveryWorkspaceId = Objects.requireNonNull(nonceWorkspace.getId());
        UUID recoveryEntry = UUID.randomUUID();
        transactions.executeWithoutResult(status -> journal.record(
                recoveryEntry,
                PrivacyJournalKind.MEMBERSHIP_ENDED,
                Map.of("workspaceId", recoveryWorkspaceId, "accountId", targetId, "endedBy", "ADMIN")));
        // An admin's request about the person: its address and browser are the admin's.
        fixtureRows.update(
                "INSERT INTO auth_event(id,account_id,acting_account_id,event_type,result,ip_inet,user_agent,occurred_at)"
                        + " VALUES (996099,?,?,'ACCOUNT_STATUS_CHANGED','SUCCESS','192.0.2.7'::inet,?,now())",
                targetId,
                administratorId,
                ADMIN_BROWSER);
        // An approval that the upgrade marked, without a check.
        String approved = "{\"APPROVED\":{\"checks\":[],\"evaluatedAt\":\"2026-10-01T00:01:00.000000Z\"}}";
        fixtureRows.update(
                "UPDATE feedback SET checks = CAST(? AS jsonb), item_tool='GITHUB' WHERE id = ?",
                approved,
                onWork.getId());
        var preview = personData.preview(administratorId, targetId, List.of());
        UUID requestId = preview.request().getId();
        PersonScope frozen =
                mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        // The runtime holds what the person typed into their workflow conversation.
        var held = mapper.createObjectNode().put("ok", true);
        held.putObject("value").putArray("inputs").add("The input of the workflow conversation");
        doReturn(held)
                .when(runtime)
                .post(eq("control"), anyLong(), startsWith("calibration:"), anyString(), endsWith("/export"), any());
        doReturn(SharedTestDoubles.runtimeState("canceled"))
                .when(runtime)
                .post(eq("control"), anyLong(), startsWith("calibration:"), anyString(), endsWith("/erase"), any());
        var export = personDataSteps.previewFile(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        assertThat(counts)
                .containsKeys(
                        "github.pull_request",
                        "github.pull_request_assignee",
                        "github.review",
                        "github.comment",
                        "gitlab.merge_request",
                        "gitlab.merge_request_assignee",
                        "gitlab.reviewer",
                        "gitlab.note");
        var outlineStores = export.path("stores");
        assertFigmaExport(outlineStores, figmaSubject);
        var memberships = outlineStores.path("outline.collection_membership");
        assertThat(memberships.size()).isOne();
        assertThat(memberships.get(0).propertyNames())
                .containsExactlyInAnyOrder("workspace_id", "connection_id", "collection_id", "permission");
        assertThat(memberships.get(0).path("collection_id").asLong()).isEqualTo(999000L);
        assertThat(memberships.get(0).path("permission").asString()).isEqualTo("read");
        var groups = outlineStores.path("outline.group_membership");
        assertThat(groups.size()).isOne();
        assertThat(groups.get(0).propertyNames())
                .containsExactlyInAnyOrder("workspace_id", "connection_id", "group_id");
        assertThat(groups.get(0).path("workspace_id").asLong()).isEqualTo(firstWorkspace);
        assertThat(groups.get(0).path("connection_id").asLong()).isEqualTo(outlineConnection.getId());
        assertThat(groups.get(0).path("group_id").asString()).isEqualTo("group-999000");
        var readers = outlineStores.path("outline.document_user");
        assertThat(readers.size()).isOne();
        assertThat(readers.get(0).propertyNames())
                .containsExactlyInAnyOrder(
                        "workspace_id", "connection_id", "document_id", "revision", "guest", "checked_at");
        assertThat(readers.get(0).path("document_id").asLong())
                .isEqualTo(outlineStores
                        .path("outline_comment")
                        .get(0)
                        .path("document_id")
                        .asLong());
        var comment = outlineStores.path("outline_comment").get(0);
        assertThat(comment.path("author_subject").asString()).isEqualTo(outlineSubject);
        assertThat(comment.path("body").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
        assertThat(comment.has("resolver_subject")).isFalse();
        var resolution = outlineStores.path("outline_comment_resolver").get(0);
        assertThat(resolution.path("resolver_subject").asString()).isEqualTo(outlineSubject);
        assertThat(resolution.has("body")).isFalse();
        assertThat(outlineStores
                        .path("outline_revision")
                        .get(0)
                        .path("author_subject")
                        .asString())
                .isEqualTo(outlineSubject);
        Set<String> nonPersonalProjections = Set.of(
                "slack_monitored_channel",
                "workspace_onboarding_settings",
                // A frozen reply makes the erasure wait for Slack's delete, so this all-stores erasure holds none.
                // SlackAnswerErasureIntegrationTest erases a person with frozen replies.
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
            var request = personDataSteps.preview(personData, requestId);
            var file =
                    mapper.createObjectNode().put("schemaVersion", "1.0").put("generatedAt", Instant.EPOCH.toString());
            file.set("scope", mapper.valueToTree(request.scope()));
            var expected = file.putObject("stores");
            for (var store : TestDataOwner.contributors(catalogs)) {
                var keys = Objects.requireNonNull(request.selections().get(store.store()));
                var rows = PersonDataBundles.records(store, keys, request.scope());
                expected.set(store.store(), mapper.valueToTree(rows));
                assertThat(export.path("stores").path(store.store()).toString())
                        .as(store.store())
                        .isEqualTo(mapper.writeValueAsString(rows));
            }
            PersonDataParity.sameFile(file, export);
        });
        var calibration = export.path("stores").path("workflow_conversation");
        assertThat(calibration)
                .singleElement()
                .satisfies(row -> assertThat(row.path("inputs"))
                        .extracting(JsonNode::asString)
                        .containsExactly("The input of the workflow conversation"));
        assertThat(export.path("stores").path("review_target")).singleElement().satisfies(row -> {
            assertThat(row.path("person_account_id").asLong()).isEqualTo(targetId);
            assertThat(row.path("check_id").asString())
                    .isEqualTo(subject.result().toString());
            assertThat(row.propertyNames()).doesNotContain("closure", "closure_digest");
        });
        assertThat(export.path("stores").path("artifact")).singleElement().satisfies(row -> {
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("workspace_id", "id", "created_at", "expires_at");
        });
        assertThat(export.path("stores").propertyNames()).doesNotContain("run_event", "artifact_dependency");
        assertThat(export.path("stores").path("gitlab.group_member"))
                .extracting(row -> row.path("origin").asString())
                .containsExactlyInAnyOrder("INHERITED", "INVITED");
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

        assertThat(export.toString()).doesNotContain("credential-canary", "unrelated-profile-canary");
        assertThat(counts.get("feedback")).isEqualTo(6L);
        assertThat(preview.externalDeliveries()).isEmpty();
        // Each delivered feedback has its own conversation copy.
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
                                targetDerived.stream().map(DerivedConversation::deliveredId),
                                Stream.of(onWork.getId(), secondWork.getId()))
                        .map(UUID::toString)
                        .toList());
        // One of them is the earlier check that saw the same problem, and one belongs to the
        // private review that the person asked for and names nobody.
        assertThat(counts.get("review_check")).isEqualTo(6L);
        assertThat(export.path("stores").path("review_check"))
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
        assertThat(export.path("stores").path("feedback_response"))
                .anySatisfy(row ->
                        assertThat(row.path("comment").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY));
        assertThat(counts.get("check_mark")).isEqualTo(3L);
        assertThat(export.path("stores").path("check_mark"))
                .allSatisfy(row -> assertThat(row.path("reason").asString())
                        .isIn("Correction before access request", PersonErasureAllStoresFixture.CANARY));
        assertThat(counts.get("config_audit_event_membership_subject")).isEqualTo(5L);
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
        assertThat(counts.get("slack_message")).isEqualTo(2L);
        counts.forEach((store, count) -> assertThat(
                        (long) export.path("stores").path(store).size())
                .as("Frozen preview/export parity for %s", store)
                .isEqualTo(count));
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
        assertThat(removals.isRemoved(target.getServerId(), target.getNativeId().toString(), null))
                .isTrue();
        assertThat(removals.isRemoved(other.getServerId(), other.getNativeId().toString(), null))
                .isFalse();
        for (var derived : targetDerived) {
            assertThat(conversation.refusal(derived.workspaceId(), targetAccount.getId()))
                    .contains(ConversationRefusal.PERSON_ERASED);
            assertThat(conversation.refusal(derived.workspaceId(), otherAccount.getId()))
                    .isNotEqualTo(Optional.of(ConversationRefusal.PERSON_ERASED));
        }
        for (SlackThread shared : sharedThreads) {
            assertThat(sources.isSuppressed(shared.getWorkspaceId(), "slack.thread", shared.getItemId()))
                    .isTrue();
            assertThat(sources.isSuppressed(-1L, "slack.thread", shared.getItemId()))
                    .isFalse();
        }
        var ownerJdbc = PostgreSQLTestContainer.ownerJdbc();
        // The erasure waits for no server; the server that holds the folders removes them in its next pass.
        personData.run(requestId);
        assertThat(fixtureRows.queryForObject(
                        "SELECT requested_by_id IS NULL AND report IS NULL FROM review WHERE id=?",
                        Boolean.class,
                        trial))
                .isTrue();

        String session = calibration.get(0).path("id").asString();
        verify(runtime, timeout(10_000).atLeastOnce())
                .post(
                        eq("control"),
                        eq(firstWorkspace),
                        eq("calibration:" + session),
                        eq("system"),
                        eq(session + "/erase"),
                        any());

        selected.run(() -> allStores.assertNoPersonalContentOrReferences(subject.account(), mapper));
        allStores.assertDisputedCheckAnonymized(firstWorkspace, disputedCheck);
        assertThat(ownerJdbc.queryForList(
                        """
                SELECT identity_id FROM outline.document_user WHERE workspace_id=? AND connection_id=?
                UNION ALL
                SELECT identity_id FROM outline.collection_membership WHERE workspace_id=? AND connection_id=?
                UNION ALL
                SELECT identity_id FROM outline.group_membership WHERE workspace_id=? AND connection_id=?
                """,
                        Long.class,
                        firstWorkspace,
                        outlineConnection.getId(),
                        firstWorkspace,
                        outlineConnection.getId(),
                        firstWorkspace,
                        outlineConnection.getId()))
                .containsExactly(otherOutlineIdentity, otherOutlineIdentity, otherOutlineIdentity);
        assertThat(ownerJdbc.queryForList("""
                SELECT reason FROM review_target WHERE workspace_id=? AND review_id=? AND person_account_id=?
                    AND closure IS NULL AND closure_digest IS NULL AND closed_at IS NOT NULL
                """, String.class, firstWorkspace, subject.review(), otherId))
                .as("The other person's target keeps its status and loses the shared checks")
                .containsExactly("WITHHELD");
        assertThat(allStores.completeCasesOf(otherId))
                .as("another person's saved cases in both workspaces")
                .hasSize(2)
                .containsExactlyInAnyOrderElementsOf(otherCases);
        String placements = "SELECT count(*) FROM comment_placement WHERE workspace_id=? AND owner_id=?";
        for (var work : List.of(onWork, secondWork)) {
            assertThat(fixtureRows.queryForObject(placements, Long.class, work.getWorkspaceId(), work.getId()))
                    .isZero();
        }
        assertThat(fixtureRows.queryForObject(placements, Long.class, otherWork.getWorkspaceId(), otherWork.getId()))
                .isOne();
        assertThat(selected.call(otherSourceRows::snapshot))
                .as("another person's GitHub, GitLab and Outline source rows")
                .isEqualTo(preservedSourceRows);
        var receipt = personData.get(requestId).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(ownerJdbc.queryForList("SELECT id FROM llm_budget WHERE workspace_id = ?", personalSpace))
                .isEmpty();
        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, personalSpace))
                .isZero();
        assertThat(receipt.getScopeJson()).isNull();
        assertThat(receipt.getSelectionsJson()).isNull();
        Map<String, Long> completed = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        Map<String, Long> expectedReceipts = new TreeMap<>(counts);
        // ReviewText removes copies of the person's words before the stores run. The two Checks that
        // cite the same problem and the private Check contain the canary. Their feedback and its basis
        // go with them. A store's receipt counts only the rows that the store itself removed.
        Map<String, Long> removedWithCopies = Map.of(
                "review_check", 3L,
                "review_item", 3L,
                "feedback", 2L,
                "feedback_basis", 3L,
                "feedback_copy", 1L,
                "feedback_response", 1L,
                "check_mark_created_actor", 1L,
                "check_mark_removed_actor", 1L,
                "evidence_author", 1L,
                "problem", 1L);
        removedWithCopies.forEach(
                (store, removed) -> expectedReceipts.put(store, Objects.requireNonNull(counts.get(store)) - removed));
        // Retained controls report no removal. Earlier steps clear the decision, resolver and copied
        // identity. The same person requested the review and reviewed it, so the reviewer step also
        // removes the requester. The session look tells the sessions and removes no row.
        for (String store : List.of(
                "review_occasion",
                "github.reviewer_requester",
                "gitlab.reviewer_requester",
                "review_item_copied_identity",
                "identity_restriction",
                "privacy_journal",
                "git_repository_history",
                "installation_account",
                "session_look",
                "feedback_decision_actor",
                "product_feedback_resolver")) {
            expectedReceipts.put(store, 0L);
        }
        assertThat(completed)
                .as("store receipts, including the explicit retained/cascade exceptions")
                .isEqualTo(expectedReceipts);
        assertThat(fixtureRows.queryForObject(
                        "SELECT kind FROM privacy_journal WHERE entry_id=?", String.class, recoveryEntry))
                .isEqualTo("MEMBERSHIP_ENDED");
        // Both closures may retain only anonymised, tombstone or control rows. The store of each such row says why
        // nothing of the person is left in it. A store that needs no such exception any more must lose it.
        var resolvedAfter = resolver.resolve(targetAccount.getId(), frozen.identities());
        Map<String, Long> reselected = asPerson(resolvedAfter, () -> registry.counts(registry.select(resolvedAfter)));
        var frozenAfter = asPerson(frozen, () -> registry.select(frozen));
        Map<String, List<Long>> remaining = new TreeMap<>();
        for (var store : registry.stores()) {
            long resolvedRows = Objects.requireNonNull(reselected.get(store.store()));
            long frozenRows = Objects.requireNonNull(frozenAfter.get(store.store()))
                    .rows()
                    .size();
            if (resolvedRows != 0 || frozenRows != 0) remaining.put(store.store(), List.of(resolvedRows, frozenRows));
        }
        // A fresh lookup no longer finds the author. Only the frozen document id still points to
        // the team document, so a retry can tell sessions that read it to forget the person's words.
        assertThat(remaining.remove("session_look")).containsExactly(0L, 1L);
        assertThat(Objects.requireNonNull(frozenAfter.get("session_look")).rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns())
                        .containsEntry("workspace_id", Long.toString(firstWorkspace))
                        .containsEntry("looked", Looked.item(outlineItem)));
        assertThat(remaining.keySet())
                .as("Rows still selected after erasure [re-resolved, frozen]: %s", remaining)
                .isEqualTo(RETAINED_AFTER_ERASURE);
        assertThat(registry.stores())
                .allSatisfy(store -> assertThat(List.of(
                                asPerson(
                                        resolvedAfter,
                                        () -> store.left(resolvedAfter).rows()),
                                asPerson(frozen, () -> store.left(frozen).rows())))
                        .as("rows left in %s [re-resolved, frozen]", store.store())
                        .allSatisfy(rows -> assertThat(rows).isEmpty()));
        assertThat(accounts.findById(Objects.requireNonNull(targetAccount.getId()))
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(Account.Status.DELETED);
        assertThat(fixtureRows.queryForObject("""
            SELECT display_name='deleted-account' AND primary_email IS NULL AND primary_email_verified_at IS NULL
              AND time_zone IS NULL AND ai_choice IS NULL AND ai_choice_at IS NULL AND ai_choice_wording IS NULL
              AND NOT feedback_delivery_enabled AND NOT public_activity_visible
              AND passkey_user_handle IS NULL AND NOT passkey_protection_enabled AND NOT passkey_recovery_required
              AND first_agreement_answered_at IS NULL
            FROM account WHERE id=?
            """, Boolean.class, targetAccount.getId()))
                .isTrue();
        for (long userId : List.of(target.getId(), githubUser.getId())) {
            assertThat(fixtureRows.queryForObject("""
                SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                FROM provider_user WHERE id=?
                """, Boolean.class, userId)).isTrue();
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE active_request_id=?", Long.class, requestId))
                .isZero();
        for (var identity : frozen.identities()) {
            assertThat(removals.isRemoved(identity.serverId(), identity.subject(), identity.teamId()))
                    .as("suppression remains for each native identity")
                    .isTrue();
        }
        for (var derived : targetDerived) {
            assertThat(conversation.refusal(derived.workspaceId(), targetAccount.getId()))
                    .contains(ConversationRefusal.PERSON_ERASED);
        }
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE actor_account_id=?"
                                + " AND acting_account_id IS NULL",
                        Long.class,
                        otherAccount.getId()))
                .isEqualTo(2L);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE"
                                + " entity_type='WORKSPACE_ROLE' AND entity_id='ERASED' AND"
                                + " (old_value::jsonb)->>'role'='MEMBER' AND (new_value::jsonb)->>'role'='ADMIN'"
                                + " AND actor_account_id=?",
                        Long.class,
                        administrator.getId()))
                .isEqualTo(2L);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE entity_type='ACTIVITY_AUTOMATION'"
                                + " AND entity_id='ERASED' AND actor_account_id=?",
                        Long.class,
                        administrator.getId()))
                .isEqualTo(2L);
        for (SlackThread shared : sharedThreads) {
            long threadId = shared.getId();
            assertThat(fixtureRows.queryForObject(
                            "SELECT message_count FROM slack.thread WHERE id=?", Integer.class, threadId))
                    .isEqualTo(1);
            assertThat(fixtureRows.queryForObject(
                            "SELECT cardinality(participant_account_ids) FROM slack.thread" + " WHERE id=?",
                            Integer.class,
                            threadId))
                    .isEqualTo(1);
        }
        for (var contributor : TestDataOwner.contributors(catalogs)) {
            assertThat(asPerson(
                            otherPrimaryScope,
                            () -> PersonDataBundles.records(
                                    contributor,
                                    Objects.requireNonNull(otherSelection.get(contributor.store())),
                                    otherPrimaryScope)))
                    .as("Another person's %s rows", contributor.store())
                    .isEqualTo(otherRows.get(contributor.store()));
        }
        var completedEffects = PersonDataParity.Effects.read(receipt, allStores, otherSourceRows);
        personData.requestErasure(requestId, administratorId, false, false);
        personData.run(requestId);
        completedEffects.assertUnchanged(
                PersonDataParity.Effects.read(personData.get(requestId).request(), allStores, otherSourceRows));
    }

    @Test
    void shouldRequireExactProviderKeysInsteadOfUsingSlackActorCaches() {
        IdentityProvider scm = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://cache-gitlab.example.org"));
        IdentityProvider slack =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        ProviderUser target = users.saveAndFlush(TestUserFactory.createUser(42L, "cached-person", scm));
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("cached-person"));
        membership(workspace, target);
        message(workspace, null, "TCACHE", "100.1", "100.1", "UCACHE", target, "Captured contribution");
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
        ProviderUser target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", scm));
        Account administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        administrator = accounts.saveAndFlush(administrator);
        long administratorId = Objects.requireNonNull(administrator.getId());
        var preview = personData.preview(
                administratorId, null, List.of(new PersonIdentity(Objects.requireNonNull(scm.getId()), "42", null)));
        administrator.setOrganizationAdmin(false);
        accounts.saveAndFlush(administrator);
        assertThatThrownBy(() -> personData.requestErasure(preview.request().getId(), administratorId, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
        assertThat(personData.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(removals.isRemoved(target.getServerId(), target.getNativeId().toString(), null))
                .isFalse();
        assertThat(users.findById(target.getId()).orElseThrow().getLogin()).isEqualTo("target");
    }

    @Test
    void shouldPreserveActualAdministratorWhenAnotherAdministratorUsesThePersonsOwnPreview() {
        Account person = new Account("Person");
        person = accounts.saveAndFlush(person);
        Account administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        administrator = accounts.saveAndFlush(administrator);
        long personId = Objects.requireNonNull(person.getId());
        long administratorId = Objects.requireNonNull(administrator.getId());
        var preview = personData.preview(personId, personId, List.of());
        UUID requestId = preview.request().getId();
        assertThatThrownBy(() -> personData.requestErasure(requestId, personId, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Another organization admin");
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
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        List<DerivedConversation> affected = new ArrayList<>();
        for (int index = 0; index < 2; index++) {
            var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("secondary-" + index));
            var derived = seedDerivedConversation(workspace, 1000L + index, other);
            affected.add(derived);
            var copiedCheck = practiceCheckRepository
                    .findById(derived.practiceCheckIds().getFirst())
                    .orElseThrow();
            modelFixtures.copied(
                    copiedCheck,
                    new PersonCopyIdentity("GITLAB", Objects.requireNonNull(provider.getId()), "42", null));
            checkMarks.saveAndFlush(CheckMark.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(copiedCheck.getWorkspaceId())
                    .checkId(copiedCheck.getId())
                    .createdById(administratorId)
                    .reason("OTHER-REVIEW-MARK-CANARY")
                    .createdAt(Instant.now())
                    .build());
        }
        var unrelatedWorkspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("secondary-keep"));
        var unrelated = seedDerivedConversation(unrelatedWorkspace, 2000L, other);

        var preview = personData.preview(
                administratorId,
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
        UUID requestId = preview.request().getId();
        var scope = mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        assertThat(scope.names())
                .as("the request keeps the names, because the restriction removes the profile")
                .contains("target");
        var export = personDataSteps.previewFile(
                exportRunner, personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        assertThat(export.toString())
                .doesNotContain("Result title", "Practice guidance for developer", "OTHER-REVIEW-MARK-CANARY");
        assertThat(export.path("stores").path("review_check"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(affected.stream()
                        .map(derived -> derived.practiceCheckIds().getFirst().toString())
                        .toList());
        assertThat(export.path("stores").path("feedback"))
                .extracting(row -> row.path("id").asString())
                .containsExactlyInAnyOrderElementsOf(affected.stream()
                        .map(derived -> derived.preparedId().toString())
                        .toList());
        assertThat(export.path("stores").path("check_mark")).hasSize(2);
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        assertThat(counts.get("review_check")).isEqualTo(2L);
        assertThat(counts.get("feedback")).isEqualTo(2L);

        assertThat(export.toString())
                .doesNotContain(
                        "OTHER-PROFILE-CANARY",
                        "credential-canary",
                        "Practice guidance for developer",
                        "context/conversation.json");
        personData.requestErasure(requestId, administratorId, true, false);
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        for (var derived : affected) {

            assertThat(practiceCheckRepository.findById(
                            derived.practiceCheckIds().getFirst()))
                    .isEmpty();
            assertThat(practiceCheckRepository.findById(
                            derived.practiceCheckIds().getLast()))
                    .isPresent();
            assertThat(feedbackRepository.findById(derived.preparedId())).isEmpty();
            assertThat(feedbackRepository.findById(derived.deliveredId())).isPresent();
        }
        assertThat(practiceCheckRepository.findById(unrelated.practiceCheckIds().getFirst()))
                .isPresent();
        assertThat(users.findById(other.getId()).orElseThrow().getLogin()).isEqualTo("OTHER-PROFILE-CANARY");
        assertThat(removals.isRemoved(target.getServerId(), target.getNativeId().toString(), null))
                .isTrue();
        personData.run(requestId);
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private long link(Account account, IdentityProvider provider, String subject, @Nullable String team) {
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(Objects.requireNonNullElse(team, ""));
        return Objects.requireNonNull(links.saveAndFlush(link).getId());
    }

    private Account accountFor(ProviderUser user) {
        var existing = links.findActiveByProviderSubject(
                user.getServerId(), user.getNativeId().toString(), null);
        if (existing.isPresent()) return existing.get().getAccount();
        var account = accounts.saveAndFlush(new Account(user.getLogin()));
        link(
                account,
                providers.findById(user.getServerId()).orElseThrow(),
                user.getNativeId().toString(),
                null);
        return account;
    }

    private void membership(Workspace workspace, ProviderUser user) {
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountFor(user).getId()));
        memberships.saveAndFlush(membership);
    }

    private SlackThread slackThread(
            Workspace workspace, long connection, String team, String root, ProviderUser... participants) {
        SlackThread thread = new SlackThread();
        thread.setWorkspaceId(workspace.getId());
        thread.setConnectionId(connection);
        thread.setItemId(WorkFixtures.supply(
                        workspace.getId(),
                        connection,
                        ThreadEvents.THREAD,
                        SlackThreadRemoval.place(team, "C1", root),
                        null)
                .itemId());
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
            @Nullable Long connection,
            String team,
            String root,
            String timestamp,
            String nativeUser,
            ProviderUser member,
            String text) {
        SlackMessage message = new SlackMessage();
        message.setWorkspaceId(workspace.getId());
        message.setConnectionId(connection);
        message.setSlackTeamId(team);
        message.setSlackChannelId("C1");
        message.setSlackThreadTs(root);
        message.setSlackTs(timestamp);
        message.setAuthorSlackUserId(nativeUser);
        message.setAuthorAccountId(accountFor(member).getId());
        message.setText(text);
        slackMessages.saveAndFlush(message);
    }

    private record DerivedConversation(
            List<UUID> practiceCheckIds, UUID preparedId, UUID deliveredId, UUID jobId, long workspaceId) {}

    private DerivedConversation seedDerivedConversation(Workspace workspace, long threadId, ProviderUser owner) {
        var item = WorkFixtures.supply(
                workspace.getId(),
                WorkFixtures.active(workspace.getId(), ThreadEvents.THREAD),
                ThreadEvents.THREAD,
                Long.toString(threadId),
                null);
        return seedDerivedConversation(workspace, item, owner, false);
    }

    private DerivedConversation seedDerivedConversation(
            Workspace workspace, ItemRef item, ProviderUser owner, boolean withProblem) {
        var work = modelFixtures.work(workspace, "conv-practice-" + workspace.getId() + "-" + owner.getId(), item);
        var first = withProblem
                ? modelFixtures.checkWithProblem(
                        work,
                        Objects.requireNonNull(accountFor(owner).getId()),
                        "Result title",
                        PersonErasureAllStoresFixture.CANARY)
                : modelFixtures.check(
                        work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        var second = modelFixtures.check(
                work, Objects.requireNonNull(accountFor(owner).getId()), "Result title");
        List<UUID> practiceCheckIds = List.of(first.getId(), second.getId());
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
                .postedAt(Instant.now())
                .createdAt(Instant.now())
                .build());
        return new DerivedConversation(
                practiceCheckIds, prepared.getId(), delivered.getId(), work.job(), workspace.getId());
    }
}
