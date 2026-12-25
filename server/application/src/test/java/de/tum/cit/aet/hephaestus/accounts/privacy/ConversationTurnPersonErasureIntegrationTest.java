package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A person erasure and the Hephaestus turns of another member that run while it fails and resumes: what {@code fetch_context}
 * copied of the person before the last step must not stay.
 */
class ConversationTurnPersonErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SharedEventRecorder events;

    private final MeterRegistry meters = new SimpleMeterRegistry();

    /** The address of the test's own GitLab, so its people are no other test's. */
    private final String origin = "https://" + Unique.name("heph-erasure") + ".example.test";

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private AccountDeletion accountDeletion;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityRepository links;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ConversationPersonDataCatalog conversationCatalog;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationEntryService entryService;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ExportGenerationWorker exportWorker;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private OwnerScope ownerScope;

    /** The erasure of a developer's own account and conversations. */
    private PersonDataService ownErasure() {
        return TestErasure.of(beans)
                .only(
                        "conversation_entry",
                        "conversation_turn",
                        "conversation",
                        "identity",
                        "account",
                        ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                .build();
    }

    @Autowired
    private ConnectionRepository connections;

    /** The developer's workspace and conversation, and the erasure of another member that the test runs. */
    private record Erasure(
            Workspace workspace, Conversation main, PersonDataService service, UUID requestId, long adminId) {}

    /** Requests and runs the erasure of the target, whose data a turn's {@code fetch_context} copies. */
    private Erasure requestErasure(PersonDataContributor source) {
        return requestErasure(source, false);
    }

    private Erasure requestErasure(PersonDataContributor source, boolean targetLeft) {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, origin);
        User target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        User developer = users.saveAndFlush(TestUserFactory.createUser(84L, "developer", provider));
        Workspace workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("ask-erasure")));
        membership(workspace, target);
        membership(workspace, developer);
        if (targetLeft)
            jdbc.update(
                    "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                    workspace.getId(),
                    accountFor(target));
        Conversation main = conversations.findOrCreateMain(workspace.getId(), accountFor(developer));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        PersonDataService service = serviceWith(source);
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID requestId = Objects.requireNonNull(
                        transaction().execute(status -> service.preview(adminId, null, identities)))
                .request()
                .getId();
        var erasure = new Erasure(workspace, main, service, requestId, adminId);
        run(erasure);
        return erasure;
    }

    /** Confirms the erasure (again, after a failure) and runs it. */
    private void run(Erasure erasure) {
        transaction()
                .executeWithoutResult(status ->
                        erasure.service().requestErasure(erasure.requestId(), erasure.adminId(), true, false));
        ErasureFixtures.run(erasure.service(), erasure.requestId());
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactions);
    }

    private ConversationEntry toolResultOf(Workspace workspace, ConversationTurn turn) {
        List<ConversationEntry> stored =
                ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId());
        return stored.stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.TOOL_RESULT)
                .findFirst()
                .orElseThrow();
    }

    /**
     * The turns ended while the erasure was stopped: the resumed step redacts what they stored. A turn that is still
     * running when the step commits cannot end after it, because the step revokes its sandbox
     * ({@code TurnSandboxRunKindIntegrationTest}).
     */
    @Test
    void shouldEraseTheToolResultsOfTurnsThatRanWhileTheErasureFailedAndResumed() {
        assertThat(registry.stores().getLast().store()).isEqualTo(ConversationEntryRepository.COPIES_PERSON_DATA_STORE);
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.FAILED);
        ConversationTurn whileFailed = ask(erasure.workspace(), erasure.main(), "Who reviews the API?");
        end(whileFailed, "Alex does.");
        ConversationTurn acrossResume = ask(erasure.workspace(), erasure.main(), "And who merges?");
        end(acrossResume, "Alex merges.");
        run(erasure);

        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        for (ConversationTurn turn : List.of(whileFailed, acrossResume)) {
            assertThat(toolResultOf(erasure.workspace(), turn)).satisfies(result -> {
                assertThat(result.isRedacted()).isTrue();
                assertThat(String.valueOf(result.getPayload())).doesNotContain("Target's open review");
            });
            assertThat(ConversationLedgerFixtures.turnEntries(
                            entityManager, erasure.workspace().getId(), turn.getId()))
                    .filteredOn(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                    .allSatisfy(entry -> {
                        assertThat(entry.isRedacted()).isTrue();
                        assertThat(entry.getText()).isEmpty();
                        assertThat(String.valueOf(entry.getPayload())).doesNotContain("Alex");
                    });
        }
    }

    /** With {@code upgraded}, an earlier release stored the output, and the upgrade converts both rows before the resume. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheSummaryInAnotherPersonsConversationThatCoversACopyOfTheErasedPersonsData(boolean upgraded)
            throws Exception {
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        ConversationTurn turn = ask(erasure.workspace(), erasure.main(), "Who reviews the API?");
        end(turn, "Alex does.");
        ConversationEntry copy = toolResultOf(erasure.workspace(), turn);
        ConversationEntry kept = entryService.append(
                erasure.workspace().getId(), erasure.main().getId(), ConversationLedgerFixtures.hephaestus("Later"));
        ConversationEntry summary = entryService.append(
                erasure.workspace().getId(),
                erasure.main().getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.SUMMARY,
                        ConversationEntry.Surface.APP,
                        "Target's open review is with Alex",
                        ConversationLedgerFixtures.compaction(
                                ConversationLedgerFixtures.piId(),
                                "Target's open review is with Alex",
                                ConversationLedgerFixtures.piIdOf(kept)),
                        null,
                        null,
                        null));
        if (upgraded) {
            jdbc.update(
                    "UPDATE conversation_entry SET payload = jsonb_set(payload, '{message,content,0,text}', ?::jsonb)"
                            + " WHERE id = ?",
                    "\"Target's open review\"",
                    copy.getId());
            convertStoredOutputs();
            assertThat(jdbc.queryForObject(
                            "SELECT bool_and(redacted_at IS NULL AND payload::text NOT LIKE ?) FROM conversation_entry"
                                    + " WHERE id IN (?, ?)",
                            Boolean.class,
                            "%Target's open review%",
                            copy.getId(),
                            summary.getId()))
                    .as("the upgrade converted both rows and redacted none")
                    .isTrue();
        }
        events.clear();

        run(erasure);

        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        // The workspace's turns may read less: the context change revokes its sandboxes.
        assertThat(events.of(
                        ConversationLedgerEvents.ContextChanged.class,
                        ConversationLedgerEvents.ContextChanged::workspaceId,
                        erasure.workspace().getId()))
                .isNotEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT redacted_at IS NOT NULL AND text = '' AND COALESCE(payload::text, '') NOT LIKE ?"
                                + " FROM conversation_entry WHERE id = ?",
                        Boolean.class,
                        "%Target's open review%",
                        summary.getId()))
                .as("the summary over the copy holds none of the erased person's words")
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?",
                        Boolean.class,
                        copy.getId()))
                .isTrue();
    }

    /** Runs the statements of the upgrade that converts the stored outputs and summaries (ADR 0154, decision 5). */
    private void convertStoredOutputs() throws Exception {
        var changelog = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/changelog/next/*-refactor-stored-outputs-become-notes.xml");
        assertThat(changelog).hasSize(1);
        var statements = Pattern.compile("<sql splitStatements=\"false\"><!\\[CDATA\\[(.*?)]]>", Pattern.DOTALL)
                .matcher(changelog[0].getContentAsString(StandardCharsets.UTF_8))
                .results()
                .map(statement -> statement.group(1))
                .toList();
        assertThat(statements).hasSize(2);
        statements.forEach(jdbc::execute);
    }

    /** The developer's own erasure: a turn that runs meanwhile stores nothing, and the conversation goes. */
    @Test
    void shouldDiscardTheRunningTurnOfADeveloperWhoseErasureRuns() {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, origin);
        User developer = users.saveAndFlush(TestUserFactory.createUser(86L, "developer", provider));
        long developerId = accountFor(developer);
        Workspace workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("own-erasure")));
        membership(workspace, developer);
        Conversation main = conversations.findOrCreateMain(workspace.getId(), developerId);
        ConversationTurn running = ask(workspace, main, "Who merges?");
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "86", null));
        PersonDataService personData = ownErasure();
        UUID requestId = Objects.requireNonNull(
                        transaction().execute(status -> personData.preview(adminId, null, identities)))
                .request()
                .getId();
        transaction().executeWithoutResult(status -> personData.requestErasure(requestId, adminId, true, false));

        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Alex merges.")),
                        null,
                        null));
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), running.getId()))
                .noneSatisfy(entry -> assertThat(entry.getKind()).isEqualTo(ConversationEntry.Kind.ANSWER));
        ErasureFixtures.run(personData, requestId);

        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE workspace_id = ?",
                        Long.class,
                        workspace.getId()))
                .isZero();
    }

    @Test
    void shouldEraseAnAnswerThatUsesEarlierContextWithoutAnotherToolCall() {
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        ConversationTurn earlier = ask(erasure.workspace(), erasure.main(), "Who reviews?");
        end(earlier, "Alex reviews.");
        ConversationTurn later = ask(erasure.workspace(), erasure.main(), "And who merges?");
        turns.end(
                later.getWorkspaceId(),
                later.getId(),
                later.getAttempt(),
                Objects.requireNonNull(later.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Alex merges.")),
                        null,
                        null));

        run(erasure);

        assertThat(ConversationLedgerFixtures.turnEntries(
                        entityManager, erasure.workspace().getId(), later.getId()))
                .filteredOn(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.isRedacted()).isTrue();
                    assertThat(entry.getText()).isEmpty();
                    assertThat(String.valueOf(entry.getPayload())).doesNotContain("Alex");
                });
    }

    /** The Slack retention erased the tool result, and the answer after it still holds what the result copied. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswerAfterAToolResultThatTheRetentionErased(boolean personLeft) {
        Erasure erasure = requestErasure(sourceThatFailsOnce(), personLeft);
        ConversationTurn turn = ask(erasure.workspace(), erasure.main(), "Who reviews the API?");
        end(turn, "Alex reviews it.");
        endRetentionOf(erasure.workspace(), turn);

        run(erasure);

        assertThat(answersOf(erasure.workspace(), turn))
                .isNotEmpty()
                .allSatisfy(answer -> assertThat(answer.isRedacted()).isTrue());
        assertThat(ConversationLedgerFixtures.turnEntries(
                        entityManager, erasure.workspace().getId(), turn.getId()))
                .filteredOn(entry -> entry.getKind() == ConversationEntry.Kind.USER)
                .singleElement()
                .satisfies(question -> assertThat(question.isRedacted()).isFalse());
    }

    /**
     * The retention deleted the thread too, so no row says who wrote in the channel. A person known only from Slack is
     * then erased in each workspace that read a channel of their Slack, and in no other.
     */
    @ParameterizedTest
    @CsvSource({"true, ACTIVE, true", "true, PENDING, false", "false, ACTIVE, false"})
    void shouldEraseTheAnswersWhereAChannelOfThePersonsSlackWasRead(boolean theirSlack, String state, boolean erased) {
        String team = "T" + Unique.id();
        String teamId = theirSlack ? team : "T" + Unique.id();
        String person = "U" + Unique.id();
        Erasure earlier = requestErasure(sourceThatFailsOnce());
        run(earlier);
        Workspace workspace = earlier.workspace();
        ConversationTurn turn = ask(workspace, earlier.main(), "What did the channel say?");
        end(turn, "Alex wrote about the API.");
        endRetentionOf(workspace, turn);
        // A disconnect deletes the channel rows and keeps the consent history.
        var connection = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(teamId, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        jdbc.update(
                "INSERT INTO slack_channel_consent_event (workspace_id, slack_channel_id, to_state, created_at)"
                        + " VALUES (?, 'C-ERASED', ?, now())",
                workspace.getId(),
                state);
        var slack = IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(slack.getId()), person, team));
        UUID requestId = Objects.requireNonNull(
                        transaction().execute(status -> earlier.service().preview(earlier.adminId(), null, identities)))
                .request()
                .getId();

        run(new Erasure(workspace, earlier.main(), earlier.service(), requestId, earlier.adminId()));

        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(answersOf(workspace, turn))
                .isNotEmpty()
                .allSatisfy(answer -> assertThat(answer.isRedacted()).isEqualTo(erased));
    }

    /** As the Slack retention does: the result is erased, and the answers after it stay. */
    private void endRetentionOf(Workspace workspace, ConversationTurn turn) {
        entryService.redactCopyingToolResults(workspace.getId(), null, null);
        assertThat(toolResultOf(workspace, turn).isRedacted()).isTrue();
        assertThat(answersOf(workspace, turn))
                .isNotEmpty()
                .allSatisfy(answer -> assertThat(answer.isRedacted()).isFalse());
    }

    private List<ConversationEntry> answersOf(Workspace workspace, ConversationTurn turn) {
        return ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()).stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .toList();
    }

    /**
     * #5238: the erasure selects only the workspaces where the person's data is. A turn of another workspace that runs
     * across it ends and keeps what it wrote.
     */
    @Test
    void shouldKeepTheEntriesOfATurnInAnotherWorkspaceThatRanAcrossTheErasure() {
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, origin);
        User elsewhere = users.saveAndFlush(TestUserFactory.createUser(168L, "elsewhere", provider));
        Workspace other =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("ask-erasure-other")));
        membership(other, elsewhere);
        Conversation otherMain = conversations.findOrCreateMain(other.getId(), accountFor(elsewhere));
        ConversationTurn running = ask(other, otherMain, "Who reviews the API?");

        run(erasure);
        end(running, "Sam does.");

        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(turns.require(other.getId(), running.getId()).getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, other.getId(), running.getId()))
                .filteredOn(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .isNotEmpty()
                .allSatisfy(entry -> assertThat(entry.isRedacted()).isFalse())
                .anySatisfy(entry -> assertThat(entry.getText()).contains("Sam does."));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldExpireTheReadyExportOfAConversationTheErasureRedactsAndKeepAnUnrelatedOne(boolean afterRetention) {
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        ConversationTurn turn = ask(erasure.workspace(), erasure.main(), "Who reviews the API?");
        end(turn, "Alex reviews it.");
        if (afterRetention) endRetentionOf(erasure.workspace(), turn);
        long developer = erasure.main().getAccountId();
        long unrelated = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Unrelated")).getId());
        long developerExport = readyExport(developer);
        long unrelatedExport = readyExport(unrelated);
        // The erasure is active and its last step will redact the answer, so the export leaves it out (#5668).
        assertThat(new String(
                        Objects.requireNonNull(
                                export(developerExport, developer).getPayload()),
                        StandardCharsets.UTF_8))
                .contains("Who reviews the API?")
                .doesNotContain("Alex reviews it.");

        run(erasure);

        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(export(developerExport, developer)).satisfies(expired -> {
            assertThat(expired.getStatus()).isEqualTo(AccountExport.Status.EXPIRED);
            assertThat(expired.getPayload()).isNull();
        });
        assertThat(export(unrelatedExport, unrelated)).satisfies(kept -> {
            assertThat(kept.getStatus()).isEqualTo(AccountExport.Status.READY);
            assertThat(kept.getPayload()).isNotEmpty();
        });
    }

    private long readyExport(long accountId) {
        long exportId = Objects.requireNonNull(transaction().execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.save(new AccountExport(accountId)).getId();
        }));
        exportWorker.generate(exportId, accountId);
        assertThat(export(exportId, accountId).getStatus()).isEqualTo(AccountExport.Status.READY);
        return exportId;
    }

    private AccountExport export(long exportId, long accountId) {
        return Objects.requireNonNull(transaction().execute(status -> {
            ownerScope.ofJob(accountId);
            return exports.findById(exportId).orElseThrow();
        }));
    }

    @Test
    void shouldKeepTheToolResultsOfATurnThatStartedAfterTheErasureCompleted() {
        Erasure erasure = requestErasure(sourceThatFailsOnce());
        run(erasure);
        assertThat(requests.findById(erasure.requestId()).orElseThrow().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);

        ConversationTurn later = ask(erasure.workspace(), erasure.main(), "Who reviews the API?");
        end(later, "Sam does.");

        assertThat(toolResultOf(erasure.workspace(), later)).satisfies(result -> {
            assertThat(result.isRedacted()).isFalse();
            // The kept result holds its note, never the words it read (ADR 0154).
            assertThat(String.valueOf(result.getPayload())).contains("[fetch_context, run at ");
        });
    }

    @Test
    void shouldStoreNoConversationOrQuestionOfADeveloperWhoseErasureCameAfterTheAdmission() {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, origin);
        User developer = users.saveAndFlush(TestUserFactory.createUser(84L, "developer", provider));
        long developerId = accountFor(developer);
        Workspace workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug("ask-erasure")));
        membership(workspace, developer);
        Conversation main = conversations.findOrCreateMain(workspace.getId(), developerId);
        ConversationEntry parent =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hello"));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "84", null));
        PersonDataService personData = ownErasure();
        UUID requestId = Objects.requireNonNull(
                        transaction().execute(status -> personData.preview(adminId, null, identities)))
                .request()
                .getId();

        // The developer's requests passed admission before this point; their writes arrive now.
        transaction().executeWithoutResult(status -> personData.requestErasure(requestId, adminId, true, false));
        assertErased(() -> turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Late question",
                        UUID.randomUUID().toString(),
                        null,
                        null)));
        assertErased(() -> conversations.openThread(workspace.getId(), parent.getId()));
        ErasureFixtures.run(personData, requestId);
        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertErased(() -> conversations.findOrCreateMain(workspace.getId(), developerId));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation WHERE account_id = ?", Long.class, developerId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE workspace_id = ?",
                        Long.class,
                        workspace.getId()))
                .isZero();
    }

    @Test
    void shouldDeleteTheSummaryAndSearchResultOfTheErasedDevelopersConversation() {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, origin);
        User developer = users.saveAndFlush(TestUserFactory.createUser(85L, "developer", provider));
        long developerId = accountFor(developer);
        Workspace workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("copy-erasure")));
        membership(workspace, developer);
        Conversation main = conversations.findOrCreateMain(workspace.getId(), developerId);
        ConversationEntry answer = entryService.append(
                workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Alex reviews the API"));
        ConversationEntry later =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Later"));
        ConversationEntry summary = entryService.append(
                workspace.getId(),
                main.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.SUMMARY,
                        ConversationEntry.Surface.APP,
                        "Alex reviews",
                        ConversationLedgerFixtures.compaction(
                                ConversationLedgerFixtures.piId(),
                                "Alex reviews",
                                ConversationLedgerFixtures.piIdOf(later)),
                        null,
                        null,
                        null));
        ConversationEntry result = entryService.append(
                workspace.getId(),
                main.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.TOOL_RESULT,
                        ConversationEntry.Surface.APP,
                        "",
                        ConversationLedgerFixtures.toolResult(
                                ConversationLedgerFixtures.piId(),
                                "search-1",
                                "search_conversation",
                                "{\"hits\":[{\"entryId\":\"" + answer.getId()
                                        + "\",\"branch\":\"main\",\"excerpt\":\"Alex reviews the API\"}]}",
                                false),
                        null,
                        null,
                        null));
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "85", null));
        PersonDataService personData = ownErasure();
        UUID requestId = Objects.requireNonNull(
                        transaction().execute(status -> personData.preview(adminId, null, identities)))
                .request()
                .getId();

        transaction().executeWithoutResult(status -> personData.requestErasure(requestId, adminId, true, false));
        ErasureFixtures.run(personData, requestId);

        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM conversation_entry WHERE id IN (?, ?)",
                        Long.class,
                        summary.getId(),
                        result.getId()))
                .isZero();
    }

    private static void assertErased(ThrowingCallable write) {
        assertThatThrownBy(write)
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.PERSON_ERASED));
    }

    private ConversationTurn ask(Workspace workspace, Conversation main, String text) {
        var submitted = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
        return claims.claim(submitted.turn());
    }

    /** Ends the turn as a host does after a {@code fetch_context} read that copied the person's data. */
    private void end(ConversationTurn turn, String answer) {
        List<JsonNode> appended = List.of(
                ConversationLedgerFixtures.toolCall(
                        ConversationLedgerFixtures.piId(),
                        "fetch-1",
                        "fetch_context",
                        JsonNodeFactory.instance.objectNode().put("path", "review_requests.json")),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "fetch-1", "fetch_context", "Target's open review", false),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), answer));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null, null));
    }

    @ParameterizedTest
    @MethodSource("temporaryFailures")
    void shouldRetryATemporaryStoreFailureFromTheScheduledBacklogWithoutAnotherAdminConfirmation(
            RuntimeException failure) {
        Erasure erasure = requestErasure(sourceThatFailsOnce(failure));
        var failed = erasure.service().get(erasure.requestId()).request();
        assertThat(failed.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(failed.getFailureCode()).isEqualTo("STORE_ERASURE_RETRY_PENDING");
        var runner = runnerOf(erasure);
        runner.run();
        var completed = erasure.service().get(erasure.requestId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getFailureCode()).isNull();
        assertThat(completed.getScopeJson()).isNull();
    }

    static Stream<RuntimeException> temporaryFailures() {
        return Stream.of(
                new TransientDataAccessResourceException("temporary"),
                new IllegalStateException("wrapper", new TransientDataAccessResourceException("temporary")),
                new DataAccessResourceFailureException("connection unavailable"),
                new CannotCreateTransactionException("pool unavailable"));
    }

    @Test
    void shouldRetryAfterTheStoreConnectionAndItsRollbackBothFail() {
        Erasure erasure =
                requestErasure(sourceThatFails(1, () -> jdbc.execute("SELECT pg_terminate_backend(pg_backend_pid())")));
        var interrupted = erasure.service().get(erasure.requestId()).request();
        assertThat(interrupted.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(interrupted.getFailureCode()).isEqualTo("STORE_ERASURE_RETRY_PENDING");

        runnerOf(erasure).run();
        var completed = erasure.service().get(erasure.requestId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getFailureCode()).isNull();
    }

    @Test
    void shouldStopRepeatedStoreFailuresAndKeepTheRequestVisibleForAnAdmin() {
        double failuresBefore = meters.counter("person.data.erasure.failures").count();
        Erasure erasure =
                requestErasure(sourceThatFails(2, new DataAccessResourceFailureException("connection unavailable")));
        var runner = runnerOf(erasure);
        runner.run();
        var stopped = erasure.service().get(erasure.requestId()).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("STORE_ERASURE_FAILED");
        assertThat(stopped.getScopeJson()).isNotNull();
        assertThat(meters.counter("person.data.erasure.failures").count()).isEqualTo(failuresBefore + 1);
        runner.run();
        assertThat(erasure.service().get(erasure.requestId()).request().getState())
                .isEqualTo(PersonDataRequest.State.FAILED);
    }

    /**
     * The scheduled runner, which finds this erasure among the first. It passes by the requests of other tests: this
     * service has only a few stores and would erase too little for them.
     */
    private PersonDataJobRunner runnerOf(Erasure erasure) {
        assertThat(jdbc.update(
                        "UPDATE person_data_request SET created_at = TIMESTAMPTZ '2000-01-01' WHERE id = ?",
                        erasure.requestId()))
                .isOne();
        PersonDataService ownRequestOnly = mock(PersonDataService.class);
        doAnswer(call -> {
                    erasure.service().run(erasure.requestId());
                    return null;
                })
                .when(ownRequestOnly)
                .run(erasure.requestId());
        return new PersonDataJobRunner(jdbc, ownRequestOnly);
    }

    /** A source step that fails on its first run, before the last step, so the erasure fails and resumes. */
    private PersonDataContributor sourceThatFailsOnce() {
        return sourceThatFailsOnce(new IllegalStateException("source step failed"));
    }

    private PersonDataContributor sourceThatFailsOnce(RuntimeException failure) {
        return sourceThatFails(1, failure);
    }

    private PersonDataContributor sourceThatFails(int failures, RuntimeException failure) {
        return sourceThatFails(failures, () -> {
            throw failure;
        });
    }

    private PersonDataContributor sourceThatFails(int failures, Runnable fail) {
        var remaining = new AtomicInteger(failures);
        return new JdbcPersonDataStore(
                namedJdbc, mapper, "source_step", "user", "t.id = ANY(:users)", "id,name", "id", "name=NULL", 0) {
            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                long count = super.erase(selection, frozenScope);
                if (remaining.getAndDecrement() > 0) {
                    fail.run();
                }
                return count;
            }
        };
    }

    private PersonDataService serviceWith(PersonDataContributor source) {
        PersonDataContributor toolResults = conversationCatalog.contributors().stream()
                .filter(store -> store.store().equals(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .findFirst()
                .orElseThrow();
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, List.of(), new OwnerScope(jdbc)),
                new PersonDataRegistry(List.of(new ErasureSteps(List.of(source, toolResults)))),
                requests,
                new PersonDataErasureHold(suppression, removals, copyFence, mock(AdministratorWorkspaceHold.class)),
                accountDeletion,
                transactions,
                mapper,
                jdbc,
                meters,
                mock(PrivacyJournal.class),
                mock(PrivacyJournalShipping.class),
                replyDeletions);
    }

    /** The account linked to the user's provider identity, so an erasure by that identity resolves it. */
    private long accountFor(User user) {
        var existing = links.findActiveByProviderSubject(
                user.getProviderId(), user.getNativeId().toString(), null);
        if (existing.isPresent())
            return Objects.requireNonNull(existing.get().getAccount().getId());
        var account = accounts.saveAndFlush(new Account(user.getLogin()));
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(user.getProviderId());
        link.setProviderUserKey(user.getNativeId().toString());
        link.setProviderTeamId("");
        links.saveAndFlush(link);
        return Objects.requireNonNull(account.getId());
    }

    private void membership(Workspace workspace, User user) {
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountFor(user)));
        memberships.saveAndFlush(membership);
    }

    @PersonDataStores({"source_step", ConversationEntryRepository.COPIES_PERSON_DATA_STORE})
    private record ErasureSteps(List<PersonDataContributor> contributors) implements PersonDataCatalog {}
}
