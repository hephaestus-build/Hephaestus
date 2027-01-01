package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentoring.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentoring.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentoring.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter.PersonalMessageData;
import de.tum.cit.aet.hephaestus.reviews.adapter.BoardReviewExportAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.adapter.CapturedVersions;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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

class AccountContentExportIntegrationTest extends BaseIntegrationTest implements EmptyConversationHistory {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private ExportRunner runner;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private FixtureSql fixtures;

    @Autowired
    private PersonalMessageData messageData;

    @Autowired
    private FeedbackDecisionRepository decisions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private BoardStorageData submitted;

    @Autowired
    private OwnerScope owners;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldPutTheGoalGrantAndMilestoneInTheirOwnFields() {
        long workspace = WorkspaceTestFixtures.saveWithSettings(
                        workspaces, fixtures, WorkspaceTestFixtures.activeWorkspace("export-" + UUID.randomUUID()))
                .getId();
        long account = Objects.requireNonNull(data.member(workspace).getId());
        var plan = UUID.randomUUID();
        long connection = WorkFixtures.active(workspace, new ItemKind("chat.thread"));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO learning_goal(id,account_id,words,started_by,state,revision,created_at)
                VALUES (?,?,'Write tests first','PERSON','ACTIVE',1,now())
                """, UUID.randomUUID(), account);
        owner.update("""
                INSERT INTO slack.personal_context_grant
                    (workspace_id,account_id,connection_id,team_id,slack_user_id,generation,terms_version,granted_at)
                VALUES (?,?,?,?,'UUNLINKED',1,1,now())
                """, workspace, account, connection, "T" + workspace);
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

        UUID place = UUID.randomUUID();
        owner.update("""
                INSERT INTO personal_message_place
                      (organization_id,id,workspace_id,account_id,connection_id,channel,sender,native_id,revision)
                SELECT organization_id,?,id,?,?,'DPRIVATE','UUNLINKED','123.4','123.5' FROM workspace WHERE id=?
                """, place, account, connection, workspace);
        owner.update("""
                INSERT INTO personal_message_delivery
                      (organization_id,place_id,account_id,message_id,connection_id,channel,workspace_id,delivery_key,state,updated_at)
                SELECT organization_id,id,account_id,?,connection_id,channel,workspace_id,'secret-key','confirmed',now()
                FROM personal_message_place WHERE id=?
                """, UUID.randomUUID(), place);

        owner.update(
                "UPDATE integration_app SET disabled_at=now() WHERE id=(SELECT app_id FROM connection WHERE id=?)",
                connection);
        var file = export(account);
        assertThat(file.path("profile").path("goals"))
                .singleElement()
                .satisfies(goal -> assertThat(goal.path("words").asString()).isEqualTo("Write tests first"));
        assertThat(file.path("slackPersonalContext")).singleElement().satisfies(grant -> {
            assertThat(grant.path("slackTeamId").asString()).isEqualTo("T" + workspace);
            assertThat(grant.has("revokedAt")).isFalse();
        });
        assertThat(file.path("personalMessages")).singleElement().satisfies(message -> {
            assertThat(message.path("removed").asBoolean()).isFalse();
            assertThat(message.path("delivery").asString()).isEqualTo("confirmed");
        });
        assertThat(file.toString()).doesNotContain("UUNLINKED", "DPRIVATE", "secret-key");
        assertThat(file.path("mentoringPlanMilestones")).singleElement().satisfies(change -> {
            assertThat(change.path("planId").asString()).isEqualTo(plan.toString());
            assertThat(change.path("milestone").asString()).isEqualTo("merged");
            assertThat(change.path("daysLater").asInt()).isEqualTo(3);
        });
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            messageData.eraseAccount(account);
        });
        assertThat(owner.queryForObject("SELECT count(*) FROM personal_message_place WHERE id=?", Long.class, place))
                .isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM personal_message_delivery WHERE place_id=?", Long.class, place))
                .isZero();
    }

    @Test
    void shouldExportWhatTheAccountWroteAndTheFeedbackItReceivedButNotOtherPeoplesWords() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long workspace = scenario.workspace().getId();
        var other = data.member(workspace);

        var check = data.check(scenario, CheckOutcome.NOT_MET, AT);
        UUID delivered = feedback(check, account, "DELIVERED", "Name the tests after the behaviour.", AT);
        copy(delivered, workspace, 0, "POSTED", "Posted on the work.");
        copy(delivered, workspace, 1, "PLANNED", "Never posted.");
        UUID withdrawn = feedback(check, account, "DELIVERED", "Withdrawn words.", AT.plusSeconds(1));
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
        feedback(check, account, "READY", "Not delivered yet.", null);
        feedback(check, account, "REPLACED", "Replaced words.", AT.plusSeconds(2));
        feedback(
                check,
                Objects.requireNonNull(other.getId()),
                "DELIVERED",
                "Feedback for another member.",
                AT.plusSeconds(3));
        response(delivered, workspace, "DISAGREE", "The tests already say it.");

        var file = export(account);
        assertThat(file.has("profile")).isFalse();
        assertThat(file.path("slackPersonalContext")).isEmpty();
        assertThat(file.path("mentoringPlanMilestones")).isEmpty();
        var bundle = mapper.treeToValue(file, Contents.class);
        assertThat(file.path("feedbackReceived").path(0).propertyNames())
                .containsExactly(
                        "workspace",
                        "feedbackId",
                        "destination",
                        "body",
                        "pieces",
                        "createdAt",
                        "deliveredAt",
                        "erasurePending");
        assertThat(file.path("feedbackResponses").path(0).propertyNames())
                .containsSubsequence("workspace", "feedbackId", "resolution", "comment", "createdAt");
        assertThat(file.path("workspaceMemberships"))
                .extracting(row -> row.path("slug").asString())
                .contains(scenario.workspace().getWorkspaceSlug());
        assertThat(bundle.feedbackReceived())
                .extracting(FeedbackExportAdapter.Received::feedbackId)
                .containsExactly(delivered, withdrawn);
        assertThat(bundle.feedbackReceived().getFirst()).satisfies(received -> {
            assertThat(received.body()).isEqualTo("Name the tests after the behaviour.");
            assertThat(received.pieces())
                    .extracting(FeedbackExportAdapter.Piece::body)
                    .containsExactly("Posted on the work.");
            assertThat(received.withdrawnAt()).isNull();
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
            assertThat(response.adminsMayRead()).isTrue();
        });
        assertThat(mapper.writeValueAsString(file))
                .doesNotContain(
                        "Withdrawn",
                        "Never posted",
                        "Not delivered",
                        "Replaced words",
                        "another member",
                        "The wording was wrong");
    }

    /**
     * The board that a member captured, byte for byte, and what its board review observed: theirs, and no one else's.
     */
    @Test
    void shouldExportTheCapturedBoardAndTheChecksOfItsBoardReviewToTheirMemberAlone() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        long other =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        var at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        var own = submitted.review(scenario, account, "Who returns the cups?", at);
        var expired = submitted.review(data.onOtherWork(scenario), account, "An ended board", at);
        submitted.expire(expired.versionId());
        var deleted = submitted.review(data.onOtherWork(scenario), account, "A deleted board", at);
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_work WHERE id = ?", deleted.boardId());
        submitted.review(data.onOtherWork(scenario), other, "Another member's board", at);

        var file = export(account);
        var bundle = mapper.treeToValue(file, Contents.class);

        assertThat(bundle.capturedWork()).singleElement().satisfies(board -> {
            assertThat(board.versionId()).isEqualTo(own.versionId());
            assertThat(board.title()).isEqualTo("Who returns the cups?");
            assertThat(board.extent()).isEqualTo("WHOLE_PAGE");
            assertThat(new String(board.content(), StandardCharsets.UTF_8))
                    .isEqualTo(BoardStorageData.document("Who returns the cups?"));
        });
        assertThat(bundle.boardReviewChecks())
                .filteredOn(check -> check.reviewId().equals(own.reviewId()))
                .singleElement()
                .satisfies(check -> {
                    assertThat(check.versionId()).isEqualTo(own.versionId().toString());
                    assertThat(check.outcome()).isEqualTo("NOT_MET");
                    assertThat(check.summary()).isEqualTo("Who returns the cups?");
                    assertThat(check.problems()).containsExactly("Who returns the cups?");
                    assertThat(check.recordedAt()).isEqualTo(at);
                });
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM review_check WHERE id IN (?, ?)",
                        UUID.class,
                        expired.checkId(),
                        deleted.checkId()))
                .as("the hourly job has not deleted the checks yet")
                .hasSize(2);
        assertThat(mapper.writeValueAsString(file))
                .doesNotContain("Another member's board", "An ended board", "A deleted board");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Contents(
            List<FeedbackExportAdapter.Received> feedbackReceived,
            List<FeedbackExportAdapter.Response> feedbackResponses,
            List<CapturedVersions.Version> capturedWork,
            List<BoardReviewExportAdapter.Check> boardReviewChecks) {}

    private JsonNode export(long account) {
        var file = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return runner.render(new Current(account), null);
        }));
        assertThat(file.path("schemaVersion").asString()).isEqualTo("3.0");
        fields(
                file,
                "schemaVersion generatedAt account identities workspaceMemberships featureFlags preferences authEvents"
                        + " aiChoice? notificationPreferences passkeys feedbackReceived feedbackResponses"
                        + " profile? conversationHistory? slackPersonalContext personalMessages capturedWork boardReviewChecks mentoringPlanMilestones");
        fields(
                file.path("account"),
                "id displayName primaryEmail? timeZone? status createdAt passkeyProtectionEnabled");
        fields(file.path("identities"), "provider subject login? displayName? identifier? linkedAt lastLoginAt?");
        fields(file.path("workspaceMemberships"), "slug name role");
        fields(file.path("preferences"), "participateInResearch practiceFeedbackDeliveryEnabled publicActivityVisible");
        fields(file.path("authEvents"), "occurredAt? eventType? check? ip? userAgent?");
        if (file.has("aiChoice")) fields(file.path("aiChoice"), "aiChoice updatedAt wordingVersion?");
        fields(file.path("notificationPreferences"), "productFeedback workspaceAlerts productFeedbackUpdates");
        fields(file.path("passkeys"), "label createdAt? lastUsedAt?");
        fields(
                file.path("feedbackReceived"),
                "workspace feedbackId destination body? pieces createdAt deliveredAt withdrawnAt? erasurePending");
        for (var feedback : file.path("feedbackReceived")) {
            fields(feedback.path("pieces"), "kind path? startLine? endLine? body? postedAt");
        }
        fields(
                file.path("feedbackResponses"),
                "workspace feedbackId resolution? usefulness? comment? adminsMayRead createdAt");
        fields(file.path("slackPersonalContext"), "workspace? slackTeamId termsVersion grantedAt revokedAt?");
        fields(file.path("personalMessages"), "removed delivery? updatedAt?");
        fields(file.path("capturedWork"), "workspace versionId kind title? extent capturedAt expiresAt content");
        fields(
                file.path("boardReviewChecks"),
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

    private UUID feedback(ReviewCheck check, long developer, String state, String body, @Nullable Instant deliveredAt) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK',:state,:body,:at,:delivered)
            """)
                .param("id", id)
                .param("ws", check.getWorkspaceId())
                .param("review", check.getReviewId())
                .param("item", check.getItemId())
                .param("developer", developer)
                .param("state", state)
                .param("body", body)
                .param("at", Timestamp.from(AT))
                .param("delivered", deliveredAt == null ? null : Timestamp.from(deliveredAt))
                .update();
        return id;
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
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,admins_may_read,created_at)
            VALUES(:id,:ws,:feedback,:resolution,:comment,true,:at)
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
