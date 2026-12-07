package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorConversationRecoveryAdapter;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPlacePersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Ask;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Question;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Rejection;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The app's intake on the database: the rows of a question in the person's own conversation (no workspace) and in a
 * workspace conversation, the account's app message order, the retry of a client event id, the delete that a retry
 * does not undo, the refusals that store nothing, and the owner policy for both shapes. The authority capture and personal-model
 * readiness are the real ones: the instance has a personal model, and the person chose AI and confirmed it for their
 * own use.
 */
class MentorAppQuestionsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AppQuestions questions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private MentorAttemptRepository attempts;

    @Autowired
    private MentorAttempts runtime;

    @Autowired
    private AgentActions actions;

    @Autowired
    private MentorPersonDataCatalog requestExport;

    @Autowired
    private MentorPlacePersonDataCatalog messageExport;

    @Autowired
    private MentorAnswers answers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private MentorPlaces places;

    @Autowired
    private MentorPlaceRepository placeRows;

    @Autowired
    private MentorSourceRepository sources;

    @Autowired
    private MentorIntake intake;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    private final JdbcTemplate tableOwner = PostgreSQLTestContainer.ownerJdbc();

    private long owner;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        personalModel();
        owner = account();
        workspaceId = memberOfNewWorkspace(owner);
    }

    @Test
    void shouldStoreAQuestionInThePersonsOwnConversationWithNoWorkspace() {
        UUID event = UUID.randomUUID();

        Ask.Asked asked = asked(questions.ask(new Question(owner, null, event, "How do I start?", null, "Goals")));

        assertThat(asked.replayed()).isFalse();
        Map<String, @Nullable Object> source = row(
                "SELECT * FROM mentor_source WHERE account_id = ? AND native_message_id = ?", owner, event.toString());
        assertThat(source)
                .containsEntry("transport", "APP")
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("producer", "MENTOR")
                .containsEntry("state", "LIVE")
                .containsEntry("container_id", asked.placeId().toString());
        assertThat(source.get("workspace_id")).isNull();
        assertThat(source.get("binding_id")).isNull();
        assertThat(row("SELECT * FROM mentor_place WHERE id = ?", asked.placeId()))
                .containsEntry("kind", "APP")
                .containsEntry("last_seq", 1L);
        assertThat(row("SELECT * FROM mentor_message WHERE id = ?", asked.questionId()))
                .containsEntry("kind", "QUESTION")
                .containsEntry("seq", 1L)
                .containsEntry("native_id", event.toString())
                .containsEntry("text", "How do I start?")
                .containsEntry("page_context", "Goals")
                .containsEntry("request_id", asked.requestId());
        assertThat(row("SELECT * FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "OPEN")
                .containsEntry("audience_transport", "APP")
                .containsEntry("audience_container_id", asked.placeId().toString())
                .containsEntry("scope_authority", "PERSONAL")
                .containsEntry("source_id", source.get("id"));
        assertThat(tableOwner.queryForObject(
                        "SELECT state FROM mentor_attempt WHERE request_id = ?", String.class, asked.requestId()))
                .isEqualTo("QUEUED");
    }

    @Test
    void shouldNumberAppMessagesAcrossPlacesAndKeepAWorkspaceQuestionsWorkspace() {
        Ask.Asked first = asked(questions.ask(question(workspaceId, "First")));
        Ask.Asked second = asked(questions.ask(question(workspaceId, "Second")));
        Ask.Asked own = asked(questions.ask(question(null, "Mine")));
        Ask.Asked fourth = asked(questions.ask(question(workspaceId, "Back in the workspace")));

        assertThat(second.placeId()).isEqualTo(first.placeId());
        assertThat(fourth.placeId()).isEqualTo(first.placeId());
        assertThat(own.placeId()).isNotEqualTo(first.placeId());
        assertThat(seq(first.questionId())).isEqualTo(1);
        assertThat(seq(second.questionId())).isEqualTo(2);
        assertThat(seq(own.questionId())).isEqualTo(3);
        assertThat(seq(fourth.questionId())).isEqualTo(4);
        assertThat(lastSeq(first.placeId())).isEqualTo(4);
        assertThat(lastSeq(own.placeId())).isEqualTo(3);
        assertThat(tableOwner.queryForObject(
                        "SELECT s.workspace_id FROM mentor_source s JOIN mentor_request r ON r.source_id = s.id"
                                + " WHERE r.id = ?",
                        Long.class,
                        first.requestId()))
                .isEqualTo(workspaceId);
        assertThat(row("SELECT * FROM mentor_request WHERE id = ?", first.requestId()))
                .containsEntry("scope_authority", "WORKSPACE")
                .containsEntry("scope_workspace_id", workspaceId);
    }

    /** B1b: the mentor's answer to an app question goes into the question's place, numbered after it, with no parent. */
    @Test
    void shouldStoreTheAnswerToAnAppQuestionInItsPlaceAfterTheQuestion() {
        Ask.Asked asked = asked(questions.ask(question(null, "How do I start?")));

        writeAnswer(asked, "Start with one goal.");

        var answer = row("SELECT * FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'", asked.requestId());
        assertThat(answer)
                .containsEntry("place_id", asked.placeId())
                .containsEntry("seq", 2L)
                .containsEntry("parent_message_id", null)
                .containsEntry("text", "Start with one goal.");
        assertThat(row("SELECT * FROM mentor_place WHERE id = ?", asked.placeId()))
                .containsEntry("last_seq", 2L);
    }

    @Test
    void shouldNumberAWorkspaceAnswerAfterTheLatestPersonalQuestion() {
        Ask.Asked work = asked(questions.ask(question(workspaceId, "Workspace question")));
        Ask.Asked personal = asked(questions.ask(question(null, "Personal question")));

        writeAnswer(work, "Workspace answer");

        long personalSeq = seq(personal.questionId());
        assertThat(row(
                        "SELECT place_id, seq FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'",
                        work.requestId()))
                .containsEntry("place_id", work.placeId())
                .containsEntry("seq", personalSeq + 1);
        assertThat(lastSeq(work.placeId())).isEqualTo(personalSeq + 1);
        assertThat(lastSeq(personal.placeId())).isEqualTo(personalSeq);
    }

    @Test
    void shouldNumberSlackPlacesIndependentlyOfAppMessages() {
        UUID dm = UUID.randomUUID();
        UUID thread = UUID.randomUUID();
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            owners.ofJob(owner);
            assertThat(sources.insertOwner(owner)).isOne();
            assertThat(sources.lockOwner(owner)).isPresent();
            assertThat(placeRows.insertSlack(
                            dm, new MentorPlaceRepository.SlackPlace(owner, "SLACK_DM", workspaceId, 7, "D1", null)))
                    .isOne();
            assertThat(placeRows.insertSlack(
                            thread,
                            new MentorPlaceRepository.SlackPlace(
                                    owner, "SLACK_DM_THREAD", workspaceId, 7, "D1", "1700000000.000100")))
                    .isOne();
            assertThat(placeRows.nextSeq(owner, dm)).isEqualTo(1);
        });

        Ask.Asked personal = asked(questions.ask(question(null, "Personal")));
        Ask.Asked work = asked(questions.ask(question(workspaceId, "Workspace")));

        assertThat(seq(personal.questionId())).isEqualTo(1);
        assertThat(seq(work.questionId())).isEqualTo(2);
        assertThat(lastSeq(dm)).isEqualTo(1);
        assertThat(lastSeq(thread)).isZero();
        transaction.executeWithoutResult(status -> {
            holdOwner();
            assertThat(placeRows.nextSeq(owner, dm)).isEqualTo(2);
            assertThat(placeRows.nextSeq(owner, thread)).isEqualTo(1);
        });
        assertThat(lastSeq(personal.placeId())).isEqualTo(1);
        assertThat(lastSeq(work.placeId())).isEqualTo(2);
    }

    private void writeAnswer(Ask.Asked asked, String text) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            holdOwner();
            answers.write(
                    attempts.requestOf(owner, OwnerKind.PERSONAL, asked.requestId())
                            .orElseThrow(),
                    text);
        });
    }

    private void holdOwner() {
        owners.ofJob(owner);
        assertThat(sources.lockOwner(owner)).isPresent();
    }

    @Test
    void shouldReturnTheFirstQuestionForTheSameClientEventIdAndRefuseAnotherQuestionWithIt() {
        UUID event = UUID.randomUUID();
        Ask.Asked first = asked(questions.ask(new Question(owner, workspaceId, event, "Words", null, null)));

        assertThat(questions.ask(new Question(owner, workspaceId, event, "Words", null, null)))
                .isEqualTo(new Ask.Asked(first.requestId(), first.questionId(), first.placeId(), true));
        assertThat(questions.ask(new Question(owner, workspaceId, event, "Other words", null, null)))
                .isEqualTo(new Ask.Rejected(Rejection.REQUEST_ID_REUSED));
        assertThat(questions.ask(new Question(owner, null, event, "Words", null, null)))
                .as("the same id in another conversation")
                .isEqualTo(new Ask.Rejected(Rejection.REQUEST_ID_REUSED));
        assertThat(count(
                        "SELECT count(*) FROM mentor_source WHERE account_id = ? AND native_message_id = ?",
                        owner,
                        event.toString()))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM mentor_message WHERE place_id = ?", first.placeId()))
                .isEqualTo(1);

        unconfirm(owner);
        assertThat(questions.ask(new Question(owner, null, event, "Other words", null, null)))
                .as("another question with a known id is refused before the personal model is asked")
                .isEqualTo(new Ask.Rejected(Rejection.REQUEST_ID_REUSED));
    }

    @Test
    void shouldNotAskAgainWhenTheSameClientEventIdComesAfterTheDelete() {
        UUID event = UUID.randomUUID();
        Ask.Asked asked = asked(questions.ask(new Question(owner, null, event, "Words", null, null)));

        assertThat(questions.delete(owner, null, asked.questionId())).isTrue();

        assertThat(row(
                        "SELECT * FROM mentor_source WHERE account_id = ? AND native_message_id = ?",
                        owner,
                        event.toString()))
                .containsEntry("state", "DELETED");
        assertThat(row("SELECT * FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "STOPPED")
                .containsEntry("end_reason", "SOURCE_DELETED")
                .containsEntry("delivery_fence", "SOURCE_DELETED");
        assertThat(count("SELECT count(*) FROM mentor_message WHERE request_id = ?", asked.requestId()))
                .isZero();

        assertThat(questions.ask(new Question(owner, null, event, "Words", null, null)))
                .as("a retry after the delete does not recreate the question")
                .isEqualTo(new Ask.Rejected(Rejection.REQUEST_ID_REUSED));
        assertThat(count("SELECT count(*) FROM mentor_message WHERE place_id = ?", asked.placeId()))
                .isZero();
        assertThat(count(
                        "SELECT count(*) FROM mentor_request WHERE account_id = ? AND source_id = ?",
                        owner,
                        Objects.requireNonNull(row(
                                        "SELECT id FROM mentor_source WHERE account_id = ? AND native_message_id = ?",
                                        owner,
                                        event.toString())
                                .get("id"))))
                .isEqualTo(1);
    }

    @Test
    void shouldDeleteAQuestionWithItsThreadAndOnlyThePersonsOwnInItsConversation() {
        Ask.Asked top = asked(questions.ask(question(workspaceId, "Top")));
        Ask.Asked reply = asked(
                questions.ask(new Question(owner, workspaceId, UUID.randomUUID(), "Reply", top.questionId(), null)));
        long other = account();
        memberships.createMembership(workspaces.findById(workspaceId).orElseThrow(), other, WorkspaceRole.MEMBER);
        var _ = asked(questions.ask(new Question(other, workspaceId, UUID.randomUUID(), "Theirs", null, null)));

        assertThat(questions.delete(other, workspaceId, top.questionId()))
                .as("another account")
                .isFalse();
        assertThat(questions.delete(owner, null, top.questionId()))
                .as("another conversation")
                .isFalse();
        assertThat(questions.delete(owner, workspaceId, UUID.randomUUID()))
                .as("an unknown id")
                .isFalse();
        assertThat(count("SELECT count(*) FROM mentor_message WHERE place_id = ?", top.placeId()))
                .isEqualTo(2);

        assertThat(questions.delete(owner, workspaceId, top.questionId())).isTrue();

        assertThat(count("SELECT count(*) FROM mentor_message WHERE place_id = ?", top.placeId()))
                .isZero();
        assertThat(row("SELECT * FROM mentor_request WHERE id = ?", reply.requestId()))
                .as("a thread question goes with its top-level question")
                .containsEntry("end_reason", "SOURCE_DELETED");
    }

    @Test
    void shouldStoreNothingWhenTheAskIsRefused() {
        long stranger = account();
        UUID notMember = UUID.randomUUID();
        UUID notReady = UUID.randomUUID();
        UUID ownThread = UUID.randomUUID();

        assertThat(questions.ask(new Question(stranger, workspaceId, notMember, "Words", null, null)))
                .as("a person who is not a member")
                .isEqualTo(new Ask.Unavailable());
        assertThat(questions.ask(new Question(owner, null, ownThread, "Words", UUID.randomUUID(), null)))
                .as("the person's own conversation has no threads")
                .isEqualTo(new Ask.Rejected(Rejection.NOT_A_THREAD_PARENT));
        Ask.Asked top = asked(questions.ask(question(workspaceId, "Top")));
        Ask.Asked reply = asked(
                questions.ask(new Question(owner, workspaceId, UUID.randomUUID(), "Reply", top.questionId(), null)));
        assertThat(questions.ask(
                        new Question(owner, workspaceId, UUID.randomUUID(), "Nested", reply.questionId(), null)))
                .as("a thread question is no thread parent")
                .isEqualTo(new Ask.Rejected(Rejection.NOT_A_THREAD_PARENT));
        unconfirm(owner);
        assertThat(questions.ask(new Question(owner, null, notReady, "Words", null, null)))
                .isEqualTo(new Ask.Refused(PersonalReadiness.CONFIRM_SCOPE));

        for (UUID event : List.of(notMember, notReady, ownThread)) {
            assertThat(count("SELECT count(*) FROM mentor_source WHERE native_message_id = ?", event.toString()))
                    .isZero();
        }
        assertThat(count("SELECT count(*) FROM mentor_owner WHERE account_id = ?", stranger))
                .as("a refused first ask writes no owner row either")
                .isZero();
    }

    @Test
    void shouldAnswerASettledRequestFromItsReceiptWhateverThePersonalModelAllowsNow() {
        UUID event = UUID.randomUUID();
        Ask.Asked asked = asked(questions.ask(new Question(owner, null, event, "Words", null, null)));
        unconfirm(owner);

        assertThat(questions.ask(new Question(owner, null, event, "Words", null, null)))
                .as("still running work needs the personal model now")
                .isEqualTo(new Ask.Refused(PersonalReadiness.CONFIRM_SCOPE));

        tableOwner.update(
                "UPDATE mentor_request SET state = 'ANSWERED', settled_at = now() WHERE id = ?", asked.requestId());
        assertThat(questions.ask(new Question(owner, null, event, "Words", null, null)))
                .isEqualTo(new Ask.Asked(asked.requestId(), asked.questionId(), asked.placeId(), true));
        assertThat(count("SELECT count(*) FROM mentor_request WHERE account_id = ?", owner))
                .isEqualTo(1);
    }

    @Test
    void shouldShowBothShapesOnlyToTheirOwnPerson() {
        Ask.Asked own = asked(questions.ask(question(null, "Mine")));
        Ask.Asked mounted = asked(questions.ask(question(workspaceId, "Ours")));
        long other = account();
        UUID team = UUID.randomUUID();
        tableOwner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Mentor', now())",
                team,
                workspaceId);

        for (Ask.Asked asked : List.of(own, mounted)) {
            assertThat(visible(() -> owners.ofJob(other), asked))
                    .as("another account")
                    .isZero();
            assertThat(visible(() -> owners.ofTeamJob(workspaceId, team), asked))
                    .as("a team of the question's workspace")
                    .isZero();
            assertThat(visible(() -> owners.ofTeamJob(unusedWorkspace(), team), asked))
                    .as("another workspace")
                    .isZero();
            assertThat(visible(() -> owners.ofJob(owner), asked)).isEqualTo(5);
        }
    }

    @Test
    void shouldAllowNoWorkspaceOnlyOnThePersonsOwnAppQuestionAndOneQuestionPerClientEventId() {
        long binding = 7;
        assertThatThrownBy(() ->
                        tableOwner.update("""
                        INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id,
                            native_message_id, producer, revision, state, transport)
                        VALUES (gen_random_uuid(), ?, ?, NULL, 'D1', ?, 'MENTOR', '1', 'LIVE', 'SLACK')
                        """, owner, binding, UUID.randomUUID().toString()))
                .as("a Slack question keeps its workspace")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_source_workspace");
        UUID team = UUID.randomUUID();
        tableOwner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Mentor', now())",
                team,
                workspaceId);
        assertThatThrownBy(() -> tableOwner.update("""
                        INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id,
                            producer, revision, state, transport, owner_kind, team_id)
                        VALUES (gen_random_uuid(), ?, NULL, 'T1', ?, 'MENTOR', '1', 'LIVE', 'APP', 'TEAM', ?)
                        """, owner, UUID.randomUUID().toString(), team))
                .as("a team question keeps its workspace")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_source_workspace");

        UUID event = UUID.randomUUID();
        var _ = asked(questions.ask(new Question(owner, null, event, "Words", null, null)));
        assertThatThrownBy(() -> tableOwner.update(
                        """
                        INSERT INTO mentor_source(id, account_id, workspace_id, container_id, native_message_id,
                            producer, revision, state, transport)
                        VALUES (gen_random_uuid(), ?, ?, ?, ?, 'MENTOR', '1', 'LIVE', 'APP')
                        """, owner, workspaceId, UUID.randomUUID().toString(), event.toString()))
                .as("one question per client event id, in any of the person's places")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_source_app_event");
    }

    /**
     * The account owns its mentoring history, and the workspace is only the work context: a workspace purge keeps the
     * question, its place, its source and its request. The workspace conversation no longer reads them.
     */
    @Test
    void shouldKeepTheQuestionAndEndItsRequestAndEffectWhenTheWorkspaceIsPurged() {
        Ask.Asked asked = asked(questions.ask(question(workspaceId, "Before the purge")));
        UUID effect = queuedEffect(asked);
        tableOwner.update(
                "UPDATE mentor_request SET deadline = opened_at - interval '59 minutes',"
                        + " opened_at = opened_at - interval '1 hour' WHERE id = ?",
                asked.requestId());

        purgeWorkspace();

        assertKept(asked, "Before the purge");
        assertEnded(asked);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id = ?", effect))
                .isZero();
        assertThat(count("SELECT count(*) FROM agent_action WHERE idempotency_key = ?", "purge:" + effect))
                .isZero();
        assertThat(runtime.control(owner, MentorRequest.Kind.MESSAGE, 10)).isZero();
        assertEnded(asked);
        assertNoReply(asked);

        assertThat(exported(messageExport, "mentor_message")).singleElement().satisfies(message -> {
            assertThat(message.path("text").asString()).isEqualTo("Before the purge");
            assertThat(message.path("request_id").asString())
                    .isEqualTo(asked.requestId().toString());
        });
        assertThat(exported(requestExport, "mentor_request")).singleElement().satisfies(request -> {
            assertThat(request.path("id").asString())
                    .isEqualTo(asked.requestId().toString());
            assertThat(request.path("state").asString()).isEqualTo("FAILED");
            assertThat(request.path("end_reason").asString()).isEqualTo("AUTHORIZATION_CHANGED");
        });
    }

    @Test
    void shouldFenceAWorkerThatTriesToCommitWhileThePurgeHoldsItsRunningRequest() throws Exception {
        Ask.Asked asked = asked(questions.ask(question(workspaceId, "Answer in flight")));
        AttemptLease lease = runtime.claim(owner, MentorAttempt.WorkClass.INTERACTIVE, 1, Duration.ofMinutes(5))
                .getFirst();
        assertThat(lease.requestId()).isEqualTo(asked.requestId());
        assertThat(row("SELECT state FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "RUNNING");

        var purge = HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, this::purgeWorkspace);
        var commit = CompletableFuture.supplyAsync(
                () -> runtime.commit(lease, new Outcome.Answered(null, "The late answer")));
        purge.commitAfter(commit);

        assertThat(commit.join())
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.FAILED));
        assertEnded(asked);
        assertNoReply(asked);
    }

    @Test
    void shouldPurgeWhilePersonErasureLocksTheSameAppAndSlackSources() throws Exception {
        long prefix = UUID.randomUUID().getMostSignificantBits();
        UUID app = new UUID(prefix, 0);
        UUID slack = new UUID(prefix, 1);
        tableOwner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport)
                VALUES (?, ?, NULL, ?, 'app-place', ?, 'MENTOR', '1', 'LIVE', 'APP'),
                       (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1', 'LIVE', 'SLACK')
                """, app, owner, workspaceId, app.toString(), slack, owner, workspaceId, slack.toString());

        var tx = new TransactionTemplate(transactions);
        var holdingSlack = HeldTransaction.holdIn(tx, jdbc, () -> {
            owners.ofJob(owner);
            assertThat(jdbc.queryForObject("SELECT id FROM mentor_source WHERE id = ? FOR UPDATE", UUID.class, slack))
                    .isEqualTo(slack);
        });
        var purge = CompletableFuture.runAsync(this::purgeWorkspace);
        var startErasure = new CompletableFuture<Void>();
        var erasurePid = new AtomicInteger();
        var erasure = startErasure.thenRunAsync(() -> tx.executeWithoutResult(status -> {
            owners.ofJob(owner);
            erasurePid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            assertThat(jdbc.queryForObject(
                            "SELECT public.mentor_erase_member(?, 'mentor_source')", Integer.class, owner))
                    .isZero();
        }));

        // Start person erasure once the purge waits for Slack, and release Slack once both writers are waiting.
        // If the purge skipped the earlier app source, person erasure holds it and the two writers deadlock.
        holdingSlack.commitAfter(purge, () -> {
            assertThat(purge).isNotDone();
            startErasure.complete(null);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                    "SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, erasurePid.get()))
                            .isTrue());
        });
        purge.get(20, TimeUnit.SECONDS);
        erasure.get(20, TimeUnit.SECONDS);

        assertThat(count("SELECT count(*) FROM mentor_source WHERE id = ?", app))
                .isOne();
        assertThat(count("SELECT count(*) FROM mentor_source WHERE id = ?", slack))
                .isZero();
    }

    @Test
    void shouldKeepTheRequestOfAnotherWorkspaceOpen() {
        Ask.Asked purged = asked(questions.ask(question(workspaceId, "Purged workspace")));
        Ask.Asked live = asked(questions.ask(question(memberOfNewWorkspace(owner), "Live workspace")));

        purgeWorkspace();

        assertEnded(purged);
        assertThat(row("SELECT state FROM mentor_request WHERE id = ?", live.requestId()))
                .containsEntry("state", "OPEN");
    }

    private void purgeWorkspace() {
        lifecycle.purgeWorkspace(workspaces.findById(workspaceId).orElseThrow().getWorkspaceSlug());
    }

    private void assertEnded(Ask.Asked asked) {
        var request = row(
                "SELECT state, end_reason, settled_at, delivery_fence, delivery_generation FROM mentor_request WHERE"
                        + " id = ?",
                asked.requestId());
        assertThat(request)
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "AUTHORIZATION_CHANGED")
                .containsEntry("delivery_fence", "STOPPED")
                .containsEntry("delivery_generation", 1L);
        assertThat(request.get("settled_at")).isNotNull();
    }

    private void assertNoReply(Ask.Asked asked) {
        assertThat(count(
                        "SELECT count(*) FROM mentor_message WHERE request_id = ? AND kind = 'ANSWER'",
                        asked.requestId()))
                .isZero();
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE request_id = ?", asked.requestId()))
                .isZero();
        assertThat(count(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'MENTOR_EFFECT'",
                        workspaceId))
                .isZero();
    }

    private List<JsonNode> exported(PersonDataCatalog catalog, String store) {
        var contributor = catalog.contributors().stream()
                .filter(candidate -> candidate.store().equals(store))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(owner, List.of(), List.of());
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(owner);
            return contributor.export(contributor.select(person), person);
        }));
    }

    /** App intake writes no outbox effect yet. Give the open request one that the purge must withdraw. */
    private UUID queuedEffect(Ask.Asked asked) {
        UUID id = UUID.randomUUID();
        String key = "purge:" + id;
        UUID action = actions.enqueueNew(
                        new ActionRequest(
                                ActionKind.MENTOR_EFFECT,
                                workspaceId,
                                key,
                                key,
                                JsonNodeFactory.instance.objectNode().put("effectId", id.toString()),
                                owner,
                                1,
                                Instant.now().plusSeconds(600),
                                null),
                        Duration.ofMinutes(5))
                .orElseThrow();
        tableOwner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id, request_version,
                    effect_key, kind, audience_transport, audience_container_id, transport, route_team_id,
                    route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, marker, action_id, delivery_generation, created_at)
                VALUES (?, ?, 'PERSONAL', ?, ?, 1, ?, 'RECEIPT', 'APP', ?, 'APP', 'T1', 'D1', '1700000000.000100',
                    7, ?, 'U1', ?, 1, 1, 1, 'WORKSPACE', now() + interval '10 minutes', ?, ?, 0, now())
                """,
                id,
                owner,
                workspaceId,
                asked.requestId(),
                key,
                asked.placeId().toString(),
                owner,
                "f".repeat(64),
                "m".repeat(64),
                action);
        return id;
    }

    @Test
    void shouldDeleteAKeptQuestionFromTheAccountWhenTheWorkspaceIsPurged() {
        Ask.Asked asked = asked(questions.ask(question(workspaceId, "Before the purge")));

        lifecycle.purgeWorkspace(workspaces.findById(workspaceId).orElseThrow().getWorkspaceSlug());
        assertKept(asked, "Before the purge");

        assertThat(intake.delete(owner, null, asked.questionId())).isTrue();
        assertThat(count("SELECT count(*) FROM mentor_message WHERE id = ?", asked.questionId()))
                .isZero();
    }

    @Test
    void shouldDeletePersonalAndPurgedAppPlacesFromTheAccount() {
        Ask.Asked personal = asked(questions.ask(question(null, "Personal")));
        Ask.Asked purged = asked(questions.ask(question(workspaceId, "Kept after the purge")));
        Ask.Asked live = asked(questions.ask(question(memberOfNewWorkspace(owner), "Still in a workspace")));
        purgeWorkspace();

        assertThat(intake.delete(owner, null, live.questionId())).isFalse();
        new TransactionTemplate(transactions)
                .executeWithoutResult(status ->
                        assertThat(intake.deleteConversation(owner, null)).isTrue());

        assertThat(count("SELECT count(*) FROM mentor_place WHERE id IN (?, ?)", personal.placeId(), purged.placeId()))
                .isZero();
        assertThat(row("SELECT place_id FROM mentor_message WHERE id = ?", live.questionId()))
                .containsEntry("place_id", live.placeId());
    }

    /** Leaving a workspace keeps the person's history too, and the workspace conversation no longer reads it. */
    @Test
    void shouldKeepThePersonsHistoryWhenTheyLeaveTheWorkspace() {
        Ask.Asked asked = asked(questions.ask(question(workspaceId, "Before leaving")));

        memberships.leave(workspaceId, owner);

        assertKept(asked, "Before leaving");
    }

    private void assertKept(Ask.Asked asked, String text) {
        assertThat(row("SELECT * FROM mentor_message WHERE id = ?", asked.questionId()))
                .containsEntry("text", text)
                .containsEntry("place_id", asked.placeId());
        assertThat(count("SELECT count(*) FROM mentor_request WHERE id = ?", asked.requestId()))
                .isOne();
        assertThat(tableOwner.queryForObject(
                        "SELECT s.workspace_id FROM mentor_source s JOIN mentor_request r ON r.source_id = s.id"
                                + " WHERE r.id = ?",
                        Long.class,
                        asked.requestId()))
                .as("the workspace stays the question's work context")
                .isEqualTo(workspaceId);
        Hold<UUID> read = new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(owner);
            return places.workspace(owner, workspaceId);
        });
        assertThat(read).as("the workspace conversation no longer reads it").isEqualTo(Hold.missing());
    }

    /**
     * A person's delete survives an erasure-recovery restore: the fact names the deleted rows by id, a restore brings
     * them back, and the replay deletes them again. A question asked after the delete is not named, so it stays.
     */
    @Test
    void shouldDeleteTheQuestionAgainAfterARestoreAndKeepAQuestionAskedAfterTheDelete() {
        Ask.Asked deleted = asked(questions.ask(question(null, "Take this back")));
        Map<String, String> before = snapshot(deleted);

        assertThat(questions.delete(owner, null, deleted.questionId())).isTrue();
        Map<String, List<UUID>> fact = fact("mentorMessageIds", deleted.questionId());
        Ask.Asked later = asked(questions.ask(question(null, "A later question")));
        restore(before);
        replay(fact);
        Map<String, @Nullable Object> fenced =
                row("SELECT delivery_generation, settled_at FROM mentor_request WHERE id = ?", deleted.requestId());
        replay(fact);

        assertThat(row("SELECT delivery_generation, settled_at FROM mentor_request WHERE id = ?", deleted.requestId()))
                .as("a second replay changes nothing")
                .isEqualTo(fenced);
        assertThat(count("SELECT count(*) FROM mentor_message WHERE id = ?", deleted.questionId()))
                .isZero();
        assertThat(row(
                        "SELECT s.state FROM mentor_source s JOIN mentor_request r ON r.source_id = s.id WHERE r.id = ?",
                        deleted.requestId()))
                .containsEntry("state", "DELETED");
        assertThat(row("SELECT state, end_reason FROM mentor_request WHERE id = ?", deleted.requestId()))
                .containsEntry("state", "STOPPED")
                .containsEntry("end_reason", "SOURCE_DELETED");
        assertThat(row("SELECT text FROM mentor_message WHERE id = ?", later.questionId()))
                .containsEntry("text", "A later question");
        assertThat(row("SELECT state FROM mentor_request WHERE id = ?", later.requestId()))
                .containsEntry("state", "OPEN");
        assertThat(fact)
                .doesNotContainKey("workspaceId")
                .containsEntry("mentorRequestIds", List.of(deleted.requestId()));
    }

    /** A whole conversation delete names the place too, and the replay deletes a restored place again. */
    @Test
    void shouldDeleteTheWholeConversationAgainAfterARestore() {
        Ask.Asked asked = asked(questions.ask(question(workspaceId, "In the workspace")));
        Map<String, String> before = snapshot(asked);

        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> assertThat(questions.deleteConversation(owner, workspaceId))
                        .isTrue());
        Map<String, List<UUID>> fact = fact("mentorPlaceIds", asked.placeId());
        restore(before);
        replay(fact);

        assertThat(count("SELECT count(*) FROM mentor_place WHERE id = ?", asked.placeId()))
                .isZero();
        assertThat(count("SELECT count(*) FROM mentor_message WHERE id = ?", asked.questionId()))
                .isZero();
        assertThat(row("SELECT state FROM mentor_request WHERE id = ?", asked.requestId()))
                .containsEntry("state", "STOPPED");
    }

    /** Each row of the question as it was, so that a test can bring it back as a restore does. */
    private Map<String, String> snapshot(Ask.Asked asked) {
        return Map.of(
                "mentor_place",
                Objects.requireNonNull(tableOwner.queryForObject(
                        "SELECT to_jsonb(p)::text FROM mentor_place p WHERE id = ?", String.class, asked.placeId())),
                "mentor_source",
                Objects.requireNonNull(tableOwner.queryForObject(
                        "SELECT to_jsonb(s)::text FROM mentor_source s JOIN mentor_request r ON r.source_id = s.id"
                                + " WHERE r.id = ?",
                        String.class,
                        asked.requestId())),
                "mentor_request",
                Objects.requireNonNull(tableOwner.queryForObject(
                        "SELECT to_jsonb(r)::text FROM mentor_request r WHERE id = ?",
                        String.class,
                        asked.requestId())),
                "mentor_message",
                Objects.requireNonNull(tableOwner.queryForObject(
                        "SELECT to_jsonb(m)::text FROM mentor_message m WHERE id = ?",
                        String.class,
                        asked.questionId())));
    }

    /** Brings the rows back as they were before the delete, as a database restore does. */
    private void restore(Map<String, String> before) {
        tableOwner.update("""
                INSERT INTO mentor_place SELECT * FROM jsonb_populate_record(NULL::mentor_place, ?::jsonb)
                ON CONFLICT (id) DO NOTHING
                """, before.get("mentor_place"));
        tableOwner.update("""
                UPDATE mentor_source t SET state = b.state
                FROM jsonb_populate_record(NULL::mentor_source, ?::jsonb) b WHERE t.id = b.id
                """, before.get("mentor_source"));
        tableOwner.update("""
                UPDATE mentor_request t SET state = b.state, end_reason = b.end_reason, settled_at = b.settled_at,
                    delivery_fence = b.delivery_fence, delivery_generation = b.delivery_generation
                FROM jsonb_populate_record(NULL::mentor_request, ?::jsonb) b WHERE t.id = b.id
                """, before.get("mentor_request"));
        tableOwner.update("""
                INSERT INTO mentor_message SELECT * FROM jsonb_populate_record(NULL::mentor_message, ?::jsonb)
                """, before.get("mentor_message"));
    }

    /** The id lists of the recorded fact that names this id. */
    private Map<String, List<UUID>> fact(String list, UUID id) {
        String refs = Objects.requireNonNull(tableOwner.queryForObject(
                "SELECT refs::text FROM privacy_journal WHERE kind = 'CONVERSATION_ENTRIES_DELETED'"
                        + " AND jsonb_exists(refs -> ?, ?)",
                String.class,
                list,
                id.toString()));
        Map<String, List<UUID>> lists = new HashMap<>();
        JsonMapper.builder().build().readTree(refs).properties().forEach(field -> {
            if (field.getValue().isArray()) {
                List<UUID> ids = new ArrayList<>();
                field.getValue().forEach(value -> ids.add(UUID.fromString(value.stringValue())));
                lists.put(field.getKey(), ids);
            } else if (field.getKey().equals("workspaceId")) {
                lists.put("workspaceId", List.of());
            }
        });
        return lists;
    }

    /** What erasure recovery does with the fact for the person's account. */
    private void replay(Map<String, List<UUID>> fact) {
        new MentorConversationRecoveryAdapter(new NamedParameterJdbcTemplate(jdbc), owners, intake, transactions)
                .deleteAgain(
                        owner,
                        ConversationEntriesDeleted.mentor(
                                null,
                                fact.getOrDefault("mentorMessageIds", List.of()),
                                fact.getOrDefault("mentorPlaceIds", List.of()),
                                fact.getOrDefault("mentorSourceIds", List.of()),
                                fact.getOrDefault("mentorRequestIds", List.of())));
    }

    /** The question's source, place, message, request and attempt that a binding reads. */
    private int visible(Runnable bind, Ask.Asked asked) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return appCount(
                            "SELECT count(*) FROM mentor_request r JOIN mentor_source s ON s.id = r.source_id"
                                    + " WHERE r.id = ?",
                            asked.requestId())
                    + appCount("SELECT count(*) FROM mentor_place WHERE id = ?", asked.placeId())
                    + appCount("SELECT count(*) FROM mentor_message WHERE id = ?", asked.questionId())
                    + appCount("SELECT count(*) FROM mentor_request WHERE id = ?", asked.requestId())
                    + appCount("SELECT count(*) FROM mentor_attempt WHERE request_id = ?", asked.requestId());
        }));
    }

    private Question question(@Nullable Long mount, String text) {
        return new Question(owner, mount, UUID.randomUUID(), text, null, null);
    }

    private static Ask.Asked asked(Ask ask) {
        assertThat(ask).isInstanceOf(Ask.Asked.class);
        return (Ask.Asked) ask;
    }

    private long seq(UUID message) {
        return Objects.requireNonNull(
                tableOwner.queryForObject("SELECT seq FROM mentor_message WHERE id = ?", Long.class, message));
    }

    private long lastSeq(UUID place) {
        return Objects.requireNonNull(
                tableOwner.queryForObject("SELECT last_seq FROM mentor_place WHERE id = ?", Long.class, place));
    }

    private Map<String, @Nullable Object> row(String sql, Object... args) {
        return tableOwner.queryForMap(sql, args);
    }

    /** Every row, past row-level security. */
    private int count(String sql, Object... args) {
        return Objects.requireNonNull(tableOwner.queryForObject(sql, Integer.class, args));
    }

    /** Through the application role, so row-level security applies to the binding of the caller's transaction. */
    private int appCount(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, args));
    }

    private long memberOfNewWorkspace(long account) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "ask-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return Objects.requireNonNull(workspace.getId());
    }

    /** The person-data write fence admits an account with a linked identity only. */
    private long linked(Account account) {
        Account saved = accounts.saveAndFlush(account);
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("asker-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }

    /** An active account that chose cloud AI and confirmed it for their own use. */
    private long account() {
        long account = linked(new Account("Asker"));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                account);
        return account;
    }

    /** The person's choice stays, but no longer covers their own use. */
    private void unconfirm(long account) {
        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);
    }

    /** The instance's cloud personal model, priced, with both personal caps set. */
    private void personalModel() {
        var connection = connections.save(LlmCatalogTestFixtures.connection("ask-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "ask-" + System.nanoTime(), "ask-test");
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        jdbc.update(
                "INSERT INTO personal_model_assignment(tier, llm_model_id, changed_at) VALUES ('CLOUD', ?, now())"
                        + " ON CONFLICT (tier) DO UPDATE SET llm_model_id = EXCLUDED.llm_model_id,"
                        + " changed_at = EXCLUDED.changed_at",
                model.getId());
        // The test cleanup truncates the seeded singleton, so the test writes the whole row.
        jdbc.update("INSERT INTO instance_llm_settings (id, allow_workspace_connections, personal_monthly_budget_usd,"
                + " personal_account_monthly_budget_usd) VALUES (1, true, 100, 5) ON CONFLICT (id) DO UPDATE SET"
                + " personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 5");
    }

    private static long unusedWorkspace() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE - 1);
    }
}
