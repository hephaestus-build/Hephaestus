package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.context.entities.items.adapter.CapturedVersions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PersonalMessageData;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.BoardReviewExportAdapter;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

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

    @Autowired
    private RuntimeClient runtime;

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
        var program = UUID.randomUUID();
        long connection = WorkFixtures.active(workspace, new ItemKind("slack.thread"));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO plan_goal(id,account_id,words,started_by,state,revision,created_at)
                VALUES (?,?,'Write tests first','PERSON','ACTIVE',1,now())
                """, UUID.randomUUID(), account);
        owner.update("""
                WITH entry AS (
                    INSERT INTO learning_entry(workspace_id,type,key,position,state,current_version_id)
                    VALUES (?,'COMPETENCY','testing',0,'ACTIVE',
                            nextval(pg_get_serial_sequence('learning_entry_version','id')))
                    RETURNING id,type,workspace_id,current_version_id),
                version AS (
                    INSERT INTO learning_entry_version(id,workspace_id,learning_entry_id,type,number,name,summary,published_at)
                    SELECT current_version_id,workspace_id,id,type,1,'Testing','What people learn.',now() FROM entry)
                INSERT INTO plan_goal(id,account_id,workspace_id,outcome_id,outcome_chosen_as,started_by,state,created_at)
                SELECT ?,?,workspace_id,id,'Software testing','PERSON','REACHED',now()+interval '1 second' FROM entry
                """, workspace, UUID.randomUUID(), account);
        WorkspaceTestFixtures.inWorkspace(
                jdbcTemplate,
                workspace,
                rows -> assertThat(rows.update("""
                INSERT INTO slack.direct_message_grant
                    (workspace_id,account_id,connection_id,slack_user_id,granted_at)
                VALUES (?,?,?,'UUNLINKED',now())
                """, workspace, account, connection))
                        .isOne());
        owner.update("""
                INSERT INTO plan_program(id,workspace_id,draft,revision,audience,created_at,updated_at)
                VALUES (?,?,'{}',1,'NAMED_PEOPLE',now(),now())
                """, program, workspace);
        owner.update("""
                INSERT INTO plan_program_person(program_id,role,account_id,workspace_id,created_at)
                VALUES (?,'AUDIENCE',?,?,now())
                """, program, account, workspace);
        owner.update("""
                INSERT INTO plan_step(id,account_id,program_id,step_key,workspace_id,days_later,left_out,done_at)
                VALUES (gen_random_uuid(),?,?,'merged',?,3,false,now())
                """, account, program, workspace);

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
        assertThat(file.path("goals"))
                .satisfiesExactly(
                        goal -> assertThat(goal.path("words").asString()).isEqualTo("Write tests first"), goal -> {
                            assertThat(goal.path("state").asString()).isEqualTo("REACHED");
                            assertThat(goal.path("outcomeChosenAs").asString()).isEqualTo("Software testing");
                            assertThat(goal.path("outcome").path("name").asString())
                                    .isEqualTo("Testing");
                            assertThat(goal.path("workspace").path("deleted").asBoolean())
                                    .isFalse();
                            assertThat(goal.path("workspace").path("slug").asString())
                                    .isNotBlank();
                        });
        assertThat(file.path("slackDirectMessages")).singleElement().satisfies(grant -> {
            assertThat(grant.has("grantedAt")).isTrue();
            assertThat(grant.has("revokedAt")).isFalse();
        });
        assertThat(file.path("personalMessages")).singleElement().satisfies(message -> {
            assertThat(message.path("removed").asBoolean()).isFalse();
            assertThat(message.path("delivery").asString()).isEqualTo("confirmed");
        });
        assertThat(file.toString()).doesNotContain("secret-key");
        assertThat(namedFields(file)).doesNotContain("UUNLINKED", "DPRIVATE");
        assertThat(file.path("planSteps")).singleElement().satisfies(change -> {
            assertThat(change.path("programId").asString()).isEqualTo(program.toString());
            assertThat(change.path("step").asString()).isEqualTo("merged");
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

        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var delivered = data.commentAt(check, AT);
        var second = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT.plusSeconds(1));
        var withdrawn = data.commentAt(second, AT.plusSeconds(1));
        data.removeComment(second, withdrawn);
        var untold = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT.plusSeconds(2));
        slackMessage(workspace, account, "1795680000.000001", "I merge it today.");
        slackMessage(workspace, Objects.requireNonNull(other.getId()), "1795680000.000002", "Words of a colleague.");
        var work = data.onOtherWork(scenario);
        var unrelated = new ReviewIntegrationData.Scenario(work.workspace(), other, work.practice(), work.item());
        var foreign = data.commentAt(data.operationalCheck(unrelated, CheckOutcome.NOT_MET, AT), AT);
        response(foreign, workspace, "NOT_APPLICABLE", "Another person's words.");
        response(delivered, workspace, "NOT_APPLICABLE", "The tests already say it.");

        var file = export(account);
        assertThat(file.has("profile")).isFalse();
        assertThat(file.path("slackDirectMessages")).isEmpty();
        assertThat(file.path("planSteps")).isEmpty();
        var bundle = mapper.treeToValue(file, Contents.class);
        assertThat(file.path("feedbackReceived").path(0).propertyNames())
                .containsExactly("workspace", "findingId", "place", "deliveredAt", "withdrawn");
        assertThat(file.path("feedbackResponses").path(0).propertyNames())
                .containsSubsequence("workspace", "findingIds", "resolution", "comment", "createdAt");
        assertThat(file.path("workspaceMemberships"))
                .extracting(row -> row.path("slug").asString())
                .contains(scenario.workspace().getWorkspaceSlug());
        assertThat(bundle.feedbackReceived())
                .extracting(FeedbackExportAdapter.Received::findingId)
                .containsExactly(delivered, withdrawn);
        assertThat(bundle.feedbackReceived().getFirst()).satisfies(received -> {
            assertThat(received.place()).isEqualTo("WORK");
            assertThat(received.deliveredAt()).isEqualTo(AT);
            assertThat(received.withdrawn()).isFalse();
        });
        assertThat(bundle.feedbackReceived().getLast().withdrawn()).isTrue();
        assertThat(bundle.feedbackResponses()).singleElement().satisfies(response -> {
            assertThat(response.findingIds()).containsExactly(delivered);
            assertThat(response.resolution()).isEqualTo("NOT_APPLICABLE");
            assertThat(response.comment()).isEqualTo("The tests already say it.");
        });
        // Every Check about the person is in the records, also when its feedback was taken back or never sent.
        assertThat(file.path("stores").path("review_check").toString())
                .contains(
                        check.getId().toString(),
                        second.getId().toString(),
                        withdrawn.toString(),
                        untold.getId().toString());
        assertThat(file.path("stores").path("slack_message").toString()).contains("I merge it today.");
        assertThat(file.toString())
                .doesNotContain(foreign.toString(), "Another person's words.", "Words of a colleague.");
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
                    assertThat(check.question()).isEqualTo("Does the board say who does what?");
                    assertThat(check.answer()).isEqualTo("No");
                    assertThat(check.explanation()).isEqualTo("Who returns the cups?");
                    assertThat(check.findings()).containsExactly("Who returns the cups?");
                    assertThat(check.recordedAt()).isEqualTo(at);
                });
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT id FROM reviews.review_check WHERE review_id IN (?, ?)",
                                UUID.class,
                                expired.reviewId(),
                                deleted.reviewId()))
                .as("the hourly job has not deleted the checks yet")
                .hasSize(2);
        assertThat(file.toString()).doesNotContain("Another member's board");
        assertThat(namedFields(file)).doesNotContain("An ended board", "A deleted board");

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                                scenario.workspace().getId(),
                                account))
                .isOne();
        assertThat(mapper.treeToValue(export(account), Contents.class).boardReviewChecks())
                .as("the person left the workspace")
                .isEqualTo(bundle.boardReviewChecks());
    }

    @Test
    void shouldExportTheConversationsAndNotesOfThePersonAlone() {
        var scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        long account = Objects.requireNonNull(scenario.account().getId());
        long other = Objects.requireNonNull(data.member(workspace).getId());
        var sessions = new SessionStores(runtime, mapper);
        sessions.saidNothingOfASource(workspace, account);
        sessions.alsoSaidOf(workspace, account, "My note");
        sessions.saidNothingOfASource(workspace, other);
        sessions.alsoSaidOf(workspace, other, "Another member's note");

        assertThat(export(account).path("conversationHistory").toString())
                .contains("My note")
                .doesNotContain("Another member's note");
        assertThat(export(other).path("conversationHistory").toString())
                .contains("Another member's note")
                .doesNotContain("My note");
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
            return runner.render(account);
        }));
        assertThat(file.path("schemaVersion").asString()).isEqualTo("4.0");
        fields(
                file,
                "schemaVersion generatedAt leftOut account identities workspaceMemberships featureFlags preferences authEvents"
                        + " aiChoice? notificationPreferences passkeys feedbackReceived feedbackResponses recurringFeedback"
                        + " profile? conversationHistory? slackDirectMessages personalMessages capturedWork boardReviewChecks goals planSteps stores");
        fields(
                file.path("account"),
                "id displayName primaryEmail? timeZone? status createdAt passkeyProtectionEnabled");
        fields(file.path("identities"), "provider subject login? displayName? identifier? linkedAt lastLoginAt?");
        fields(file.path("workspaceMemberships"), "slug name role");
        fields(file.path("preferences"), "participateInResearch practiceFeedbackDeliveryEnabled");
        fields(file.path("authEvents"), "occurredAt? eventType? check? ip? userAgent?");
        if (file.has("aiChoice")) fields(file.path("aiChoice"), "aiChoice updatedAt wordingVersion?");
        fields(file.path("notificationPreferences"), "workspaceAlerts");
        fields(file.path("passkeys"), "label createdAt? lastUsedAt?");
        fields(file.path("feedbackReceived"), "workspace findingId place deliveredAt withdrawn");
        fields(
                file.path("feedbackResponses"),
                "workspace recurringFeedbackId? findingIds resolution? usefulness? comment? createdAt");
        fields(file.path("recurringFeedback"), "workspace headline? text? nextStep? preparedAt readAt? erasurePending");
        fields(file.path("slackDirectMessages"), "workspace? grantedAt");
        fields(file.path("personalMessages"), "removed delivery? updatedAt?");
        fields(file.path("capturedWork"), "workspace versionId kind title? extent capturedAt expiresAt content");
        fields(
                file.path("boardReviewChecks"),
                "workspace reviewId versionId? question status answer? value? total? unit? explanation? findings recordedAt");
        fields(file.path("planSteps"), "workspace programId step daysLater leftOut doneAt?");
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

    /** The file without the records of the stores. */
    private static String namedFields(JsonNode file) {
        var named = (ObjectNode) file.deepCopy();
        named.remove("stores");
        return named.toString();
    }

    private static void slackMessage(long workspace, long author, String ts, String text) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO slack.message(workspace_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text,
                    ingested_at)
                VALUES (?,'T-EXPORT','C-EXPORT',?,?,?,now())
                """, workspace, ts, author, text);
    }

    private void response(UUID feedback, long workspace, String resolution, String comment) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution,comment,created_at)
            SELECT :id,c.workspace_id,c.about_account_id,f.id,:resolution,:comment,:at
            FROM finding f JOIN review_check c ON c.workspace_id=f.workspace_id AND c.id=f.check_id
            WHERE f.workspace_id=:ws AND f.id=:feedback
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
