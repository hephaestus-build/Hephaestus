package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationExportAdapter;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.reviews.adapter.PrivateReviewExportAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.adapter.CapturedVersions;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AccountContentExportIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String CARD_WORDS = "Name each test after the behaviour it checks.";

    @Autowired
    private ExportRunner runner;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private FeedbackDecisionRepository decisions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamStorageData submitted;

    @Autowired
    private OwnerScope owners;

    private long seq;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldPutTheGoalGrantAndMilestoneInTheirOwnFields() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long workspace = scenario.workspace().getId();
        var slug = scenario.workspace().getWorkspaceSlug();
        var plan = UUID.randomUUID();
        var connection = connections.saveAndFlush(
                new Connection(workspace, IntegrationKind.SLACK, new SlackConfig("TGRANT", null, null)));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO personal_goal(account_id,goal_id,words,revision,workspace_id,workspace_revision)
                VALUES (?,?,'Write tests first',1,?,1)
                """, account, UUID.randomUUID(), workspace);
        owner.update("""
                INSERT INTO slack_personal_context_grant
                    (workspace_id,account_id,connection_id,team_id,slack_user_id,generation,terms_version,granted_at)
                VALUES (?,?,?,'TGRANT','UUNLINKED',1,1,now())
                """, workspace, account, connection.getId());
        owner.update("""
                INSERT INTO mentoring_plan(id,workspace_id,draft,revision,audience,created_at,updated_at)
                VALUES (?,?,'{}',1,'NAMED_PEOPLE',now(),now())
                """, plan, workspace);
        owner.update("""
                INSERT INTO mentoring_plan_person(plan_id,role,account_id,workspace_id,created_at)
                VALUES (?,'AUDIENCE',?,?,now())
                """, plan, account, workspace);
        owner.update("""
                INSERT INTO mentoring_plan_person_milestone(account_id,plan_id,milestone,workspace_id,days_later,left_out,done_at)
                VALUES (?,?,'merged',?,3,false,now())
                """, account, plan, workspace);

        var file = export(account);
        assertThat(file.path("personalGoal").asString()).isEqualTo("Write tests first");
        assertThat(file.path("personalGoalWorkspace").asString()).isEqualTo(slug);
        assertThat(file.path("slackPersonalContext")).singleElement().satisfies(grant -> {
            assertThat(grant.path("slackTeamId").asString()).isEqualTo("TGRANT");
            assertThat(grant.has("revokedAt")).isFalse();
        });
        assertThat(file.toString()).doesNotContain("UUNLINKED");
        assertThat(file.path("mentoringPlanMilestones")).singleElement().satisfies(change -> {
            assertThat(change.path("planId").asString()).isEqualTo(plan.toString());
            assertThat(change.path("milestone").asString()).isEqualTo("merged");
            assertThat(change.path("daysLater").asInt()).isEqualTo(3);
        });
    }

    @Test
    void shouldExportWhatTheAccountWroteAndTheFeedbackItReceivedButNotOtherPeoplesWords() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long workspace = scenario.workspace().getId();
        var other = data.member(workspace);
        UUID conversation = conversation(workspace, account);
        entry(conversation, "USER", "How do I split this pull request?", null);
        entry(conversation, "ANSWER", "Split it by the two features.", null);
        entry(conversation, "TOOL_RESULT", "A tool read someone else's work.", null);
        entry(conversation, "USER", "A message that was redacted.", AT);
        entry(
                conversation(workspace, Objects.requireNonNull(other.getId())),
                "USER",
                "Another member's message.",
                null);

        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        UUID delivered = feedback(result, account, "DELIVERED", "Name the tests after the behaviour.", AT);
        jdbc.sql("UPDATE feedback SET seen_at = :seen WHERE workspace_id = :workspace AND id = :feedback")
                .param("seen", Timestamp.from(AT.plusSeconds(5)))
                .param("workspace", workspace)
                .param("feedback", delivered)
                .update();
        copy(delivered, workspace, 0, "POSTED", "Posted on the work.");
        copy(delivered, workspace, 1, "PLANNED", "Never posted.");
        // Hephaestus shows feedback in a conversation as a card: the words are in its show_feedback call, and the
        // answer's text barely mentions them. The export reads them from that call, not from the chat receipt.
        Card card = cardAnswer(conversation, delivered, "Here is one thing to change.", CARD_WORDS);
        chatTurn(delivered, workspace, 2, card);
        UUID withdrawn = feedback(result, account, "DELIVERED", "Withdrawn words.", AT.plusSeconds(1));
        copy(withdrawn, workspace, 0, "POSTED", "Withdrawn piece.");
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace)
                .feedbackId(withdrawn)
                .actorAccountId(account)
                .action(FeedbackDecisionAction.WITHDRAW)
                .reason("The wording was wrong.")
                .decidedAt(AT.plusSeconds(60))
                .build());
        feedback(result, account, "READY", "Not delivered yet.", null);
        feedback(result, account, "REPLACED", "Replaced words.", AT.plusSeconds(2));
        feedback(result, other.getId(), "DELIVERED", "Feedback for another member.", AT.plusSeconds(3));
        response(delivered, workspace, "DISAGREE", "The tests already say it.");

        var file = export(account);
        assertThat(file.has("personalGoal")).isFalse();
        assertThat(file.has("personalGoalWorkspace")).isFalse();
        assertThat(file.path("slackPersonalContext")).isEmpty();
        assertThat(file.path("mentoringPlanMilestones")).isEmpty();
        var bundle = mapper.treeToValue(file, Contents.class);
        assertThat(file.path("conversationMessages").path(0).propertyNames())
                .containsExactly("workspace", "conversationId", "surface", "author", "text", "writtenAt");
        assertThat(file.path("feedbackReceived").path(0).propertyNames())
                .containsExactly(
                        "workspace",
                        "feedbackId",
                        "destination",
                        "body",
                        "pieces",
                        "createdAt",
                        "deliveredAt",
                        "seenAt",
                        "erasurePending");
        assertThat(file.path("feedbackResponses").path(0).propertyNames())
                .containsSubsequence("workspace", "feedbackId", "resolution", "comment", "createdAt");
        assertThat(file.path("workspaceMemberships"))
                .extracting(row -> row.path("slug").asString())
                .contains(scenario.workspace().getWorkspaceSlug());
        assertThat(bundle.conversationMessages())
                .extracting(ConversationExportAdapter.Message::author, ConversationExportAdapter.Message::text)
                .containsExactly(
                        tuple("USER", "How do I split this pull request?"),
                        tuple("ANSWER", "Split it by the two features."),
                        tuple("ANSWER", "Here is one thing to change."));
        assertThat(bundle.conversationMessages().getFirst().workspace())
                .isEqualTo(scenario.workspace().getWorkspaceSlug());
        assertThat(bundle.feedbackReceived())
                .extracting(FeedbackExportAdapter.Received::feedbackId)
                .containsExactly(delivered, withdrawn);
        assertThat(bundle.feedbackReceived().getFirst()).satisfies(received -> {
            assertThat(received.body()).isEqualTo("Name the tests after the behaviour.");
            assertThat(received.pieces())
                    .extracting(FeedbackExportAdapter.Piece::body)
                    .containsExactly("Posted on the work.", CARD_WORDS);
            assertThat(received.withdrawnAt()).isNull();
            assertThat(received.seenAt()).isEqualTo(AT.plusSeconds(5));
        });
        assertThat(bundle.feedbackReceived().getLast()).satisfies(received -> {
            assertThat(received.body()).isNull();
            assertThat(received.pieces()).isEmpty();
            assertThat(received.withdrawnAt()).isEqualTo(AT.plusSeconds(60));
        });
        assertThat(bundle.feedbackResponses()).singleElement().satisfies(response -> {
            assertThat(response.feedbackId()).isEqualTo(delivered);
            assertThat(response.resolution()).isEqualTo("DISAGREE");
            assertThat(response.comment()).isEqualTo("The tests already say it.");
            assertThat(response.ratingNote()).isEqualTo("The examples made it clear.");
            assertThat(response.ratedAt()).isEqualTo(AT.plusSeconds(20));
        });
        assertThat(mapper.writeValueAsString(file))
                .doesNotContain(
                        "someone else's work",
                        "redacted",
                        "Another member",
                        "Withdrawn",
                        "Never posted",
                        "Not delivered",
                        "Replaced words",
                        "another member",
                        "The wording was wrong");
    }

    /**
     * The board that a member captured, byte for byte, and what its private review observed: theirs, and no one else's.
     */
    @Test
    void shouldExportTheCapturedBoardAndTheObservationsOfItsPrivateReviewToTheirMemberAlone() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long other =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        var rows = new PrivateReviewRows(jdbcTemplate, transactions, submitted);
        var at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        var own = rows.review(scenario, account, "Who returns the cups?", at);
        var expired = rows.review(data.onOtherWork(scenario), account, "An ended board", at);
        rows.expire(expired.versionId());
        var deleted = rows.review(data.onOtherWork(scenario), account, "A deleted board", at);
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_work WHERE id = ?", deleted.workId());
        rows.review(data.onOtherWork(scenario), other, "Another member's board", at);

        var file = export(account);
        var bundle = mapper.treeToValue(file, Contents.class);

        assertThat(bundle.capturedWork()).singleElement().satisfies(board -> {
            assertThat(board.versionId()).isEqualTo(own.versionId());
            assertThat(board.title()).isEqualTo("Who returns the cups?");
            assertThat(board.extent()).isEqualTo("WHOLE_PAGE");
            assertThat(new String(board.content(), StandardCharsets.UTF_8))
                    .isEqualTo(PrivateReviewRows.document("Who returns the cups?"));
        });
        assertThat(bundle.privateReviewObservations())
                .filteredOn(observation -> observation.reviewId().equals(own.reviewId()))
                .singleElement()
                .satisfies(observation -> {
                    assertThat(observation.versionId())
                            .isEqualTo(own.versionId().toString());
                    assertThat(observation.outcome()).isEqualTo("NOT_MET");
                    assertThat(observation.summary()).isEqualTo("Who returns the cups?");
                    assertThat(observation.problems()).containsExactly("Who returns the cups?");
                    assertThat(observation.recordedAt()).isEqualTo(at);
                });
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM result WHERE id IN (?, ?)", UUID.class, expired.resultId(), deleted.resultId()))
                .as("the hourly job has not deleted the results yet")
                .hasSize(2);
        assertThat(mapper.writeValueAsString(file))
                .doesNotContain("Another member's board", "An ended board", "A deleted board");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Contents(
            List<ConversationExportAdapter.Message> conversationMessages,
            List<FeedbackExportAdapter.Received> feedbackReceived,
            List<FeedbackExportAdapter.Response> feedbackResponses,
            List<CapturedVersions.Version> capturedWork,
            List<PrivateReviewExportAdapter.Observation> privateReviewObservations) {}

    private JsonNode export(long account) {
        var file = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return runner.render(new Current(account), null);
        }));
        assertThat(file.path("schemaVersion").asString()).isEqualTo("3.0");
        fields(
                file,
                "schemaVersion generatedAt account identities workspaceMemberships featureFlags preferences authEvents"
                        + " aiChoice? notificationPreferences passkeys conversationMessages feedbackReceived feedbackResponses"
                        + " personalGoal? personalGoalWorkspace? slackPersonalContext capturedWork privateReviewObservations mentoringPlanMilestones");
        fields(
                file.path("account"),
                "id displayName primaryEmail? timeZone? status createdAt passkeyProtectionEnabled");
        fields(file.path("identities"), "provider subject login? displayName? identifier? linkedAt lastLoginAt?");
        fields(file.path("workspaceMemberships"), "slug name role");
        fields(file.path("preferences"), "participateInResearch practiceFeedbackDeliveryEnabled publicActivityVisible");
        fields(file.path("authEvents"), "occurredAt? eventType? result? ip? userAgent?");
        if (file.has("aiChoice")) fields(file.path("aiChoice"), "aiChoice updatedAt wordingVersion?");
        fields(file.path("notificationPreferences"), "productFeedback workspaceAlerts productFeedbackUpdates");
        fields(file.path("passkeys"), "label createdAt? lastUsedAt?");
        fields(file.path("conversationMessages"), "workspace conversationId surface author text writtenAt editedAt?");
        fields(
                file.path("feedbackReceived"),
                "workspace feedbackId destination body? pieces createdAt deliveredAt seenAt? withdrawnAt? erasurePending");
        for (var feedback : file.path("feedbackReceived")) {
            fields(feedback.path("pieces"), "kind path? startLine? endLine? body? postedAt");
        }
        fields(
                file.path("feedbackResponses"),
                "workspace feedbackId resolution? usefulness? comment? createdAt answeredAt? ratedAt? ratingNote?");
        fields(file.path("slackPersonalContext"), "workspace? slackTeamId termsVersion grantedAt revokedAt?");
        fields(file.path("capturedWork"), "workspace versionId kind title? extent capturedAt expiresAt content");
        fields(
                file.path("privateReviewObservations"),
                "workspace reviewId versionId? practice outcome summary? explanation? problems recordedAt");
        fields(file.path("mentoringPlanMilestones"), "workspace planId milestone daysLater leftOut doneAt?");
        return file;
    }

    /** The file omits null fields (marked with a question mark) and keeps the remaining fields in order. */
    private static void fields(JsonNode node, String layout) {
        if (node.isArray()) {
            for (var row : node) fields(row, layout);
            return;
        }
        var expected = Arrays.stream(layout.split(" "))
                .filter(name -> !name.endsWith("?") || node.has(name.substring(0, name.length() - 1)))
                .map(name -> name.replace("?", ""))
                .toList();
        assertThat(node.propertyNames()).containsExactlyElementsOf(expected);
    }

    private UUID conversation(long workspace, long account) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)
            VALUES(:id,:ws,:account,:at,:at)
            """)
                .param("id", id)
                .param("ws", workspace)
                .param("account", account)
                .param("at", Timestamp.from(AT))
                .update();
        return id;
    }

    private long workspaceOf(UUID conversation) {
        return jdbc.sql("SELECT workspace_id FROM conversation WHERE id=:id")
                .param("id", conversation)
                .query(Long.class)
                .single();
    }

    private UUID entry(UUID conversation, String kind, String text, @Nullable Instant redactedAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                      payload, created_at, redacted_at)
            VALUES (:id, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :seq,
                    :kind, 'APP', :text,
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :id, 'message',
                        jsonb_build_object('role', CASE :kind WHEN 'USER' THEN 'user' WHEN 'ANSWER' THEN 'assistant'
                            ELSE 'toolResult' END, 'toolName', 'read', 'toolCallId', 'call-' || :id,
                            'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', :text)))),
                    :at, :redacted)
            """)
                .param("id", id)
                .param("ws", workspaceOf(conversation))
                .param("conversation", conversation)
                .param("seq", ++seq)
                .param("kind", kind)
                .param("text", text)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .param("redacted", redactedAt == null ? null : Timestamp.from(redactedAt))
                .update();
        return id;
    }

    private UUID feedback(Result result, long developer, String state, String body, @Nullable Instant deliveredAt) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK',:state,:body,:at,:delivered)
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", developer)
                .param("state", state)
                .param("body", body)
                .param("at", Timestamp.from(AT))
                .param("delivered", deliveredAt == null ? null : Timestamp.from(deliveredAt))
                .update();
        return id;
    }

    /** The completed turn and the answer whose show_feedback call showed a card. */
    private record Card(UUID turn, UUID answer) {}

    private Card cardAnswer(UUID conversation, UUID feedback, String text, String cardWords) {
        long workspace = workspaceOf(conversation);
        UUID turn = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        jdbc.sql(ConversationTurnRunRows.insert(run, workspace, conversation, "DONE", 1))
                .update();
        jdbc.sql("""
            INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,
                                          run_id,created_at,finished_at)
            VALUES(:id,:ws,:conversation,(SELECT account_id FROM conversation WHERE id = :conversation),:request,
                   'DONE','APP',1,:run,:at,:at)
            """)
                .param("id", turn)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("request", "request-" + turn)
                .param("run", run)
                .param("at", Timestamp.from(AT))
                .update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, turn_id, seq, kind, surface,
                                            text, payload, created_at)
            VALUES (:id, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :turn,
                    :seq, 'ANSWER', 'APP', :text,
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :id, 'message', jsonb_build_object(
                        'role', 'assistant', 'content', jsonb_build_array(
                            jsonb_build_object('type', 'text', 'text', :text),
                            jsonb_build_object('type', 'toolCall', 'id', 'call-' || :id, 'name', 'show_feedback',
                                'arguments', jsonb_build_object('feedbackId', :feedback, 'text', :card))))),
                    :at)
            """)
                .param("id", id)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("turn", turn)
                .param("seq", ++seq)
                .param("text", text)
                .param("feedback", feedback.toString())
                .param("card", cardWords)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .update();
        jdbc.sql("""
            INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, turn_id, seq, kind, surface,
                                            text, payload, created_at)
            VALUES (:result, :ws, :conversation, (SELECT account_id FROM conversation WHERE id = :conversation), :turn,
                    :seq, 'TOOL_RESULT', 'APP', '',
                    jsonb_build_object('type', 'message', 'id', 'pi-' || :result, 'message', jsonb_build_object(
                        'role', 'toolResult', 'toolCallId', 'call-' || :id, 'toolName', 'show_feedback',
                        'isError', false, 'content', jsonb_build_array(
                            jsonb_build_object('type', 'text', 'text', 'Shown')))),
                    :at)
            """)
                .param("result", UUID.randomUUID())
                .param("id", id)
                .param("ws", workspace)
                .param("conversation", conversation)
                .param("turn", turn)
                .param("seq", ++seq)
                .param("at", Timestamp.from(AT.plusSeconds(seq)))
                .update();
        return new Card(turn, id);
    }

    private void chatTurn(UUID feedback, long workspace, int position, Card card) {
        jdbc.sql("""
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,chat_state,conversation_turn_id,
                                      conversation_entry_id,created_at,chat_posted_at)
            VALUES(:id,:ws,:feedback,'CHAT_TURN',:position,'POSTED',:turn,:answer,:at,:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("position", position)
                .param("turn", card.turn())
                .param("answer", card.answer())
                .param("at", Timestamp.from(AT))
                .update();
    }

    private void copy(UUID feedback, long workspace, int position, String state, String body) {
        boolean posted = state.equals("POSTED");
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'FILE_NOTE',CAST(:position AS integer),'src/Example.java',:body,:state,CAST(:at AS timestamptz),CAST(:posted AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("position", position)
                .param("body", body)
                .param("state", state)
                .param("at", Timestamp.from(AT))
                .param("posted", posted ? Timestamp.from(AT.plusSeconds(10)) : null)
                .update();
    }

    private void response(UUID feedback, long workspace, String resolution, String comment) {
        jdbc.sql("""
            INSERT INTO feedback_response
                (id,workspace_id,feedback_id,resolution,comment,created_at,usefulness,rated_at,rating_note)
            VALUES(:id,:ws,:feedback,:resolution,:comment,:at,'HELPFUL',:at,'The examples made it clear.')
            """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", feedback)
                .param("resolution", resolution)
                .param("comment", comment)
                .param("at", Timestamp.from(AT.plusSeconds(20)))
                .update();
    }
}
