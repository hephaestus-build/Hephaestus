package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateNonceStore;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

@Isolated("it fills the settings rows of the instance")
class EveryStoreErasureIntegrationTest extends AbstractAccountErasureIntegrationTest {
    private static final String ADMIN_BROWSER = "admin-browser-agent";

    @Autowired
    private ConversationAdmission conversation;

    @Autowired
    private ConversationTurnClaims claims;

    @TempDir
    private Path evidenceRoot;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private ObjectProvider<ReviewJobLifecycleService> lifecycles;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private Removals removals;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    private ResultMarkRepository resultMarks;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private OAuthStateNonceStore oauthNonces;

    @Autowired
    private IssuedJwtRepository issuedTokens;

    @Autowired
    private UserRepository users;

    @Autowired
    private SlackThreadRepository slackThreads;

    @Autowired
    private ConversationEntryRepository conversationEntryRepository;

    @Autowired
    private ConversationTurnService conversationTurns;

    @Autowired
    private ResultRepository practiceResultRepository;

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
            "person_data_request",
            "person_evidence_copy",
            "slack_thread",
            // The frozen selection names workspaces, not entries.
            ConversationEntryRepository.COPIES_PERSON_DATA_STORE);

    private @Nullable PersonErasureAllStoresFixture allStoresFixture;

    @AfterEach
    void removeTheInstanceRowsThatTheFixtureCreated() {
        if (allStoresFixture != null) allStoresFixture.removeInsertedSingletons();
    }

    /** Reads person data as the person-data job does: in a transaction bound to the person's account. */
    private <T> T asJob(long account, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(account);
            return read.get();
        }));
    }

    @Test
    void erasesTargetAcrossTwoWorkspacesAndEveryRegisteredStoreWithoutTouchingAnotherPerson() throws Exception {
        IdentityProvider scm = ownGitLab("privacy-gitlab");
        IdentityProvider slack =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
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
        var nonceWorkspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("privacy-nonce")));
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
        var workerCaptures = new EvidenceCaptures(evidenceLayout, jdbc, mapper, recorder, copyFence, workerReceipts);
        var worker = new EvidenceFolderPersonDataCatalog(
                evidenceLayout,
                jdbc,
                namedJdbc,
                mapper,
                new DefaultListableBeanFactory().getBeanProvider(ReviewAttemptCustody.class),
                new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                new DefaultListableBeanFactory().getBeanProvider(SandboxGatewaySessions.class),
                lifecycles,
                new DefaultListableBeanFactory().getBeanProvider(UnattributedResults.class));
        List<Path> targetFolders = new ArrayList<>();
        List<Path> otherFolders = new ArrayList<>();
        List<DerivedConversation> targetDerived = new ArrayList<>();
        List<DerivedConversation> otherDerived = new ArrayList<>();
        List<Long> sharedThreads = new ArrayList<>();
        List<String> slackTeams = new ArrayList<>();
        List<ConversationFeedbackCopy> copiedFeedback = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String team = "T" + Unique.id();
            slackTeams.add(team);
            Workspace workspace =
                    workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("privacy-" + index)));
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
            SlackThread shared = slackThread(workspace, "100.1", target, other);
            sharedThreads.add(shared.getId());
            message(workspace, team, "100.1", "100.1", "UTARGET", target, "Target's collected work");
            message(workspace, team, "100.1", "200.1", "UOTHER", other, "Other person's shared reply");
            SlackThread unrelated = slackThread(workspace, "300.1", other);
            message(workspace, team, "300.1", "300.1", "UOTHER", other, "Unrelated conversation");
            targetDerived.add(seedDerivedConversation(workspace, shared.getId(), target, index == 1));
            otherDerived.add(seedDerivedConversation(workspace, unrelated.getId(), other));
            copiedFeedback.add(seedFeedbackCopy(targetDerived.getLast(), otherDerived.getLast()));
            targetFolders.add(captureMountedEvidence(
                    worker, workerReceipts, workerCaptures, recorder, targetDerived.getLast(), target));
            otherFolders.add(captureMountedEvidence(
                    worker, workerReceipts, workerCaptures, recorder, otherDerived.getLast(), other));
        }
        Stream.concat(targetDerived.stream(), otherDerived.stream()).forEach(derived -> {
            keepCompositionInputs(derived);
            keepWorkPlaceHandoff(derived);
        });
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
                onWork.getId(),
                slackTeams.getFirst());
        allStores.seed(subject);
        allStores.seedScm(target.getId(), Objects.requireNonNull(scm.getId()), 997000L);
        var github = IdentityProviderFixtures.gitHub(providers);
        long targetGitHubId = Unique.id();
        String targetGitHubLogin = Unique.name("target-github");
        var githubUser = users.saveAndFlush(TestUserFactory.createUser(targetGitHubId, targetGitHubLogin, github));
        link(targetAccount, github, Long.toString(targetGitHubId), null);
        allStores.seedScm(githubUser.getId(), Objects.requireNonNull(github.getId()), 998000L);
        allStores.seedProviderEvent(firstWorkspace, targetGitHubId, PersonErasureAllStoresFixture.CANARY);
        allStores.seedResourceReader(firstWorkspace, Objects.requireNonNull(github.getId()), targetGitHubId, 998500L);
        installation(Unique.slug("all-stores-personal"), targetGitHubLogin, AccountType.USER);
        // GitHub App installations: the target's own that no admin adopted, the target's adopted one, a decision
        // that the target made as an admin, and another person's own.
        String installationRow = """
            INSERT INTO github_installation
              (installation_id, account_id, account_login, account_type, status, received_at, decided_by_account_id)
            VALUES (?, ?, ?, ?, ?, now(), ?)
            """;
        long pending = Unique.id();
        long adopted = Unique.id();
        long decided = Unique.id();
        long ofTheOther = Unique.id();
        long otherGitHubId = Unique.id();
        String otherGitHubLogin = Unique.name("other-github");
        jdbc.update(installationRow, pending, targetGitHubId, targetGitHubLogin, "USER", "PENDING", null);
        jdbc.update(installationRow, adopted, targetGitHubId, targetGitHubLogin, "USER", "ADOPTED", null);
        jdbc.update(
                installationRow,
                decided,
                Unique.id(),
                "decided-org",
                "ORGANIZATION",
                "DECLINED",
                targetAccount.getId());
        jdbc.update(installationRow, ofTheOther, otherGitHubId, otherGitHubLogin, "USER", "PENDING", null);
        var outline = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.OUTLINE, "https://privacy-outline.example.test");
        String outlineSubject = "00000000-0000-4000-8000-000000000042";
        link(targetAccount, outline, outlineSubject, null);
        var outlineConnection = connections.saveAndFlush(new Connection(
                firstWorkspace, IntegrationKind.OUTLINE, new OutlineConfig(outline.getServerUrl(), "privacy-team")));
        allStores.seedOutline(firstWorkspace, Objects.requireNonNull(outlineConnection.getId()), outlineSubject);
        var otherSourceRows = new PersonErasureAllStoresFixture(jdbc, 995100L);
        otherSourceRows.seedScm(other.getId(), Objects.requireNonNull(scm.getId()), 997100L);
        otherSourceRows.seedReplyCoverage(
                Objects.requireNonNull(otherAccount.getId()), firstWorkspace, "other-person-coverage");
        var otherGitHub = users.saveAndFlush(TestUserFactory.createUser(otherGitHubId, otherGitHubLogin, github));
        link(otherAccount, github, Long.toString(otherGitHubId), null);
        otherSourceRows.seedScm(otherGitHub.getId(), Objects.requireNonNull(github.getId()), 998100L);
        otherSourceRows.seedProviderEvent(firstWorkspace, otherGitHubId, "other-github");
        otherSourceRows.seedResourceReader(
                firstWorkspace, Objects.requireNonNull(github.getId()), otherGitHubId, 998600L);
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
        var retained = conversationTurns.submit(
                firstWorkspace,
                ownConversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Retained question",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var ownedTurn = claims.claim(retained.turn());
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
        long otherId = Objects.requireNonNull(otherAccount.getId());
        var otherSelection = asJob(otherId, () -> registry.select(otherPrimaryScope));
        Map<String, Object> otherRows = asJob(otherId, () -> {
            Map<String, Object> rows = new TreeMap<>();
            for (var contributor : registry.stores())
                rows.put(
                        contributor.store(),
                        contributor.export(
                                Objects.requireNonNull(otherSelection.get(contributor.store())), otherPrimaryScope));
            return rows;
        });
        allStores.seedRoleChangeNotifications(subject.account(), Objects.requireNonNull(otherAccount.getId()));
        allStores.seedReceivedSupportShare(
                subject.account(), Objects.requireNonNull(otherAccount.getId()), firstWorkspace);
        // A trial that read the person's work: a copy of one of their reviews, ended with its membership tried.
        UUID source = jdbc.queryForObject("""
                        SELECT r.id FROM review r WHERE r.kind='ITEM' AND EXISTS (SELECT 1 FROM result x
                         WHERE (x.review_id, x.workspace_id) = (r.id, r.workspace_id) AND x.person_account_id = ?)
                         ORDER BY r.id LIMIT 1
                        """, UUID.class, targetAccount.getId());
        UUID trial = UUID.randomUUID();
        assertThat(jdbc.update("""
                        INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(r)
                          || jsonb_build_object('id', ?::text, 'origin', 'TRIAL', 'event_id', NULL, 'batch_id', NULL,
                                                'request_key', NULL, 'request_digest', NULL, 'requested_by_id', NULL, 'status', 'COMPLETE',
                                                'stop_reason', NULL, 'report', '{"schemaVersion":1,"candidates":[]}'::jsonb))).*
                          FROM review r WHERE r.id = ?
                        """, trial.toString(), source)).isOne();
        assertThat(jdbc.update("""
                        INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                          || jsonb_build_object('review_id', ?::text))).*
                          FROM review_practice p WHERE p.review_id = ?
                        """, trial.toString(), source)).isPositive();
        assertThat(jdbc.update("""
                        INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                          || jsonb_build_object('review_id', ?::text, 'state', 'TRIED', 'result_id', NULL, 'job_id', NULL,
                                                'staged_payload', NULL, 'staged_attempt', NULL,
                                                'detail', jsonb_build_object('developerId', ?::bigint)))).*
                          FROM review_item m WHERE m.review_id = ?
                        """, trial.toString(), targetAccount.getId(), source))
                .isPositive();
        // The composer transcript of one of the person's jobs: a digest, as a run keeps it after its claim ended.
        assertThat(jdbc.update("""
                        INSERT INTO composer_transcript_part (id, workspace_id, run_id, lease_epoch, kind, digest)
                        SELECT gen_random_uuid(), j.workspace_id, j.run_id, 1, 'SERVED', 'all-stores-transcript'
                          FROM review_job j
                         WHERE EXISTS (SELECT 1 FROM result x
                                        WHERE (x.review_id, x.workspace_id) = (j.review_id, j.workspace_id)
                                          AND x.person_account_id = ?)
                         ORDER BY j.id LIMIT 1
                        """, targetAccount.getId())).isOne();
        // The person's personal space, which only its owner can enter.
        String personalSlug = Unique.personalSlug();
        Long personalSpace = jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES (?, 'Personal space', ?, 'USER', 'ACTIVE', 'PERSONAL', ?)"
                        + " RETURNING id",
                Long.class,
                personalSlug,
                personalSlug,
                targetAccount.getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                personalSpace,
                targetAccount.getId());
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
        jdbc.update("UPDATE feedback SET checks = CAST(? AS jsonb) WHERE id = ?", approved, onWork.getId());
        var preview = personData.preview(administratorId, targetId, List.of());
        UUID requestId = preview.request().getId();
        PersonScope frozen =
                mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        var export = PersonDataBundles.of(
                personData, Objects.requireNonNull(transactions.getTransactionManager()), requestId);
        Map<String, Long> counts = mapper.readValue(preview.request().getCountsJson(), new TypeReference<>() {});
        Set<String> nonPersonalProjections = Set.of(
                "organization",
                "team",
                "team_repository_permission",
                "repository",
                "outline_collection",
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
        assertThat(export.path("stores").propertyNames()).containsExactlyInAnyOrderElementsOf(counts.keySet());
        assertThat(counts.get("oauth_state_nonce")).isEqualTo(1L);
        assertThat(counts.get("client_session")).isEqualTo(1L);
        // The person's own coverage row; another person's row stays out of the selection.
        assertThat(counts.get("reply_coverage")).isEqualTo(1L);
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
                        .flatMap(result -> agentJobRepository
                                .findByReviewIdAndWorkspaceIdOrderByAvailableAtAsc(
                                        result.getReviewId(), result.getWorkspaceId())
                                .stream())
                        .map(job -> job.getId().toString())
                        .toList());
        for (var row : export.path("stores").path("review_job")) {
            assertThat(row.has("capture")).isFalse();
        }
        assertThat(export.toString())
                .doesNotContain("MOUNTED-PROFILE-CANARY", "credential-canary", "unrelated-profile-canary");
        targetFolders.forEach(path -> assertThat(path).exists());
        otherFolders.forEach(path -> assertThat(path).exists());
        assertThat(counts.get("feedback")).isEqualTo(5L);
        assertThat(preview.externalDeliveries()).isEmpty();
        // Each delivered feedback has its own conversation copy and the copy in another person's conversation.
        // The feedback on the work has the copy that the fixture's thread resolution goes with.
        assertThat(export.path("stores").path("feedback_copy"))
                .extracting(row -> row.path("feedback_id").asString())
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                targetDerived.stream()
                                        .flatMap(derived -> Stream.of(derived.deliveredId(), derived.deliveredId())),
                                Stream.of(onWork.getId()))
                        .map(UUID::toString)
                        .toList());
        // One of them is the earlier result that the fixture's problem lineage compares with, and one belongs to the
        // private review that the person asked for and names nobody.
        assertThat(counts.get("result")).isEqualTo(6L);
        assertThat(export.path("stores").path("result"))
                .filteredOn(row -> !row.path("summary").asString().equals("Result title"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("summary").asString()).isEqualTo(PersonErasureAllStoresFixture.CANARY);
                    assertThat(row.path("person_account_id").isNull()).isTrue();
                });
        assertThat(export.path("stores").path("feedback"))
                .allSatisfy(row -> assertThat(row.path("body").toString())
                        .contains("Practice guidance for developer " + target.getId()));
        assertThat(export.path("stores").path("feedback"))
                .filteredOn(
                        row -> row.path("id").asString().equals(onWork.getId().toString()))
                .singleElement()
                .satisfies(row -> assertThat(row.path("checks")).isEqualTo(mapper.readTree(approved)));
        assertThat(counts.get("result_mark")).isEqualTo(3L);
        assertThat(export.path("stores").path("result_mark"))
                .allSatisfy(row -> assertThat(row.path("reason").asString())
                        .isIn("Correction before access request", PersonErasureAllStoresFixture.CANARY));
        assertThat(counts.get("config_audit_event_membership_subject")).isEqualTo(3L);
        assertThat(counts.get("conversation")).isEqualTo(2L);
        assertThat(counts.get("conversation_entry")).isEqualTo(3L);
        // The two team workspaces, and the personal space, whose sandboxes hold the person's own copies.
        assertThat(counts.get(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isEqualTo(3L);
        assertThat(counts.get("conversation_entry_feedback_copy")).isEqualTo(2L);
        // A person export holds only the person's own data (PersonDataContributor#export).
        assertThat(export.path("stores").path("trial"))
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.has("report")).isFalse());
        assertThat(export.path("stores").path("llm_usage_event").findValues("calls"))
                .isNotEmpty()
                .allSatisfy(calls -> calls.forEach(
                        call -> assertThat(call.has("payer_account_id")).isFalse()));
        // The fixture's signer is not one of the person's logins, so the export names the commit without it.
        assertThat(export.path("stores").path("git_commit"))
                .isNotEmpty()
                .allSatisfy(row ->
                        assertThat(row.path("signature_signer_login").isNull()).isTrue());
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
        // Tool results in another member's conversation are redacted, and a composer transcript is transient and
        // derived from inputs exported elsewhere: both are erased, never exported.
        Set<String> erasedNotExported =
                Set.of(ConversationEntryRepository.COPIES_PERSON_DATA_STORE, "composer_transcript_part");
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
                .satisfies(row -> assertThat(row.path("slug").asString()).isEqualTo(personalSlug));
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
        try (var _ = RowTrigger.before(
                "conversation_entry",
                "UPDATE OF redacted_at",
                "NEW.id = '" + mixed.messageId() + "'::uuid AND NEW.redacted_at IS NOT NULL",
                "BEGIN RETURN NULL; END")) {
            ErasureFixtures.run(personData, requestId);
            assertThat(conversationEntryRepository.findById(ownOutlineCopy)).isEmpty();
            assertThat(conversationEntryRepository
                            .findById(mixed.messageId())
                            .orElseThrow()
                            .isRedacted())
                    .isFalse();
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        }

        personData.requestErasure(requestId, administratorId, false, false);
        // The erasure waits for no server; the server that holds the folders removes them in its next pass.
        ErasureFixtures.run(personData, requestId);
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
        worker.removeErasedFolders();
        targetFolders.forEach(path -> assertThat(path).doesNotExist());
        otherFolders.forEach(path -> assertThat(path).exists());
        for (var derived : targetDerived) {
            assertThat(agentJobRepository.findById(derived.jobId())).isEmpty();
        }

        allStores.assertNoPersonalContentOrReferences(subject, mapper);
        assertThat(otherSourceRows.snapshot())
                .as("another person's GitHub, GitLab and Outline source rows")
                .isEqualTo(preservedSourceRows);
        var receipt = personData.get(requestId).request();
        assertThat(receipt.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, personalSpace))
                .isZero();
        assertThat(receipt.getScopeJson()).isNull();
        assertThat(receipt.getSelectionsJson()).isNull();
        Map<String, Long> completed = PersonDataReceiptCounts.of(mapper, receipt.getCompletedJson());
        Map<String, Long> expectedReceipts = new TreeMap<>(counts);
        // Retained controls report no removal. Earlier owner steps already cleared the decision and resolver, and the
        // copies' erasure already deleted the recorded attempt inputs. A copied identity goes last, and the erasure
        // of its review item or feedback already removed it. The mentor request step's cascade already removed the
        // reply coverage. The team keeps the captured work of a submitted version.
        for (String store : List.of(
                "review_item_copied_identity",
                "feedback_copied_identity",
                "identity_restriction",
                "privacy_journal",
                "git_repository_history",
                "installation_account",
                "feedback_decision_actor",
                "product_feedback_resolver",
                "review_attempt_input",
                "team_element",
                "team_snapshot",
                "reply_coverage")) {
            expectedReceipts.put(store, 0L);
        }
        assertThat(completed)
                .as("store receipts, including the explicit retained/cascade exceptions")
                .isEqualTo(expectedReceipts);
        assertThat(jdbc.queryForObject(
                        "SELECT kind FROM privacy_journal WHERE entry_id=?", String.class, recoveryEntry))
                .isEqualTo("MEMBERSHIP_ENDED");
        // Both closures may retain only anonymised, tombstone or control rows.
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
                .isSubsetOf(RETAINED_AFTER_ERASURE);
        assertThat(accounts.findById(Objects.requireNonNull(targetAccount.getId()))
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(Account.Status.DELETED);
        assertThat(jdbc.queryForList(
                        "SELECT installation_id FROM github_installation WHERE installation_id IN (?,?,?,?)",
                        Long.class,
                        pending,
                        adopted,
                        decided,
                        ofTheOther))
                .as("the target's unadopted installation goes; the adopted one and another person's stay")
                .containsExactlyInAnyOrder(adopted, decided, ofTheOther);
        assertThat(jdbc.queryForObject(
                        "SELECT decided_by_account_id IS NULL AND status = 'DECLINED' FROM github_installation"
                                + " WHERE installation_id = ?",
                        Boolean.class,
                        decided))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT account_login IS NULL AND account_id IS NULL AND status = 'ADOPTED'"
                                + " FROM github_installation WHERE installation_id = ?",
                        Boolean.class,
                        adopted))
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
        for (var contributor : registry.stores()) {
            // Only the Hephaestus messages that copied the erased person's feedback change in another conversation.
            assertThat(withoutErasedCopies(
                            contributor.store(),
                            asJob(
                                    otherId,
                                    () -> contributor.export(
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
        ErasureFixtures.run(personData, requestId);
        assertThat(personData.get(requestId).request().getCompletedJson()).isEqualTo(receipt.getCompletedJson());
    }

    private SlackThread slackThread(Workspace workspace, String root, User... participants) {
        SlackThread thread = new SlackThread();
        thread.setWorkspaceId(workspace.getId());
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs(root);
        thread.setParticipantAccountIds(Arrays.stream(participants)
                .mapToLong(user -> Objects.requireNonNull(accountFor(user).getId()))
                .toArray());
        thread.setMessageCount(participants.length);
        return slackThreads.saveAndFlush(thread);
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
        return evidenceRoot
                .resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
    }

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
        var turn = claims.claim(submitted.turn());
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
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(), null, null));
        assertThat(jdbc.update(
                        "UPDATE conversation_entry SET turn_id=? WHERE workspace_id=? AND id IN (?,?)",
                        turn.getId(),
                        workspaceId,
                        derived.toolResultId(),
                        derived.messageId()))
                .isEqualTo(2);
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
        var store = registry.stores().stream()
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
            assertThat(store.export(new PersonDataSelection(List.of(key)), frozen))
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
        var store = registry.stores().stream()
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
            assertThat(store.export(new PersonDataSelection(List.of(key)), frozen))
                    .singleElement()
                    .satisfies(row -> assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "workspace_id"));
        });
    }
}
