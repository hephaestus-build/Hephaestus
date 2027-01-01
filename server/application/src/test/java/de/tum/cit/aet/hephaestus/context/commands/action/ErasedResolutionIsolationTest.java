package de.tum.cit.aet.hephaestus.context.commands.action;

import static de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport.fixtureScope;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * #6460: the erased resolution that feedback deletion applies ends the hold of unresolved, uncertain work writes of one
 * owner in one workspace, and changes no other row.
 */
class ErasedResolutionIsolationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionStore store;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    private long workspace;
    private long otherWorkspace;
    private UUID owner;

    @BeforeEach
    void createWorkspaces() {
        workspace = workspace();
        otherWorkspace = workspace();
        owner = UUID.randomUUID();
    }

    @Test
    void shouldEndOnlyTheUnresolvedWorkWritesOfTheSameWorkspaceAndOwner() {
        UUID post = uncertain(workspace, FeedbackSendAction.POST, workLane(workspace), key(owner, "1:POST"));
        UUID edit = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO agent_action (id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,
                    state,stop_reason,attempts,max_attempts,next_attempt_at,created_at,updated_at,write_started_at,
                    ended_at,wanted,seen)
                VALUES (:id,:workspace,'WORK_COMMENT','EDIT',:lane,:key,:deliveryKey,
                    'UNCERTAIN','WRITE_UNCONFIRMED',1,3,now(),now(),now(),now(),now(),'PRESENT','UNKNOWN')
                """)
                .param("id", edit)
                .param("workspace", workspace)
                .param("lane", workLane(workspace))
                .param("key", key(owner, "2:EDIT"))
                .param("deliveryKey", "v0:" + edit)
                .update();

        UUID otherWorkspacePost =
                uncertain(otherWorkspace, FeedbackSendAction.POST, workLane(otherWorkspace), key(owner, "3:POST"));
        UUID live = enqueued(workspace, FeedbackSendAction.POST, workLane(workspace), key(owner, "4:POST"));
        UUID resolved = uncertain(workspace, FeedbackSendAction.POST, workLane(workspace), key(owner, "5:POST"));
        assertThat(actions.resolveUncertainty(workspace, resolved, UncertaintyResolution.FOUND))
                .isTrue();
        UUID retract = uncertain(workspace, FeedbackSendAction.RETRACT, "feedback:" + owner, key(owner, "6:RETRACT"));
        UUID prefixClash =
                uncertain(workspace, FeedbackSendAction.POST, workLane(workspace), "feedback:" + owner + "x:1:POST");
        UUID otherOwner =
                uncertain(workspace, FeedbackSendAction.POST, workLane(workspace), key(UUID.randomUUID(), "1:POST"));
        var postBefore = row(post);
        var editBefore = row(edit);
        var otherWorkspaceBefore = row(otherWorkspacePost);
        var liveBefore = row(live);
        var resolvedBefore = row(resolved);
        var retractBefore = row(retract);
        var prefixClashBefore = row(prefixClash);
        var otherOwnerBefore = row(otherOwner);

        int ended = Objects.requireNonNull(
                transaction.execute(status -> actions.resolveErased(workspace, List.of("feedback:" + owner + ":"))));

        assertThat(ended).isOne();
        assertThat(row(post)).as("only the resolution changes").isEqualTo(with(postBefore, "ERASED"));
        assertThat(row(edit)).isEqualTo(editBefore);
        assertThat(row(post)).containsEntry("state", "UNCERTAIN");
        assertThat(row(otherWorkspacePost))
                .as("the same owner in another workspace keeps its hold")
                .isEqualTo(otherWorkspaceBefore);
        assertThat(row(live)).as("a live action").isEqualTo(liveBefore);
        assertThat(row(resolved)).as("an action with its proof").isEqualTo(resolvedBefore);
        assertThat(row(resolved)).containsEntry("uncertainty_resolution", "FOUND");
        assertThat(row(retract)).as("a retract").isEqualTo(retractBefore);
        assertThat(row(prefixClash))
                .as("an owner whose id starts with the same characters")
                .isEqualTo(prefixClashBefore);
        assertThat(row(otherOwner)).as("an owner that is not listed").isEqualTo(otherOwnerBefore);
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace(
                        "erased-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());
    }

    private static String workLane(long workspaceId) {
        return "work-target:" + workspaceId + ":github:123#" + UUID.randomUUID();
    }

    private static String key(UUID feedbackId, String send) {
        return "feedback:" + feedbackId + ":" + send;
    }

    private UUID enqueued(long workspaceId, FeedbackSendAction operation, String lane, String idempotencyKey) {
        return actions.enqueue(ActionRequest.keyedByIdempotency(
                FeedbackSendAdapter.KIND,
                workspaceId,
                lane,
                idempotencyKey,
                JsonNodeFactory.instance.objectNode(),
                new ActionRequest.Options(null, 3, null, null, fixtureScope(operation), operation)));
    }

    /** The write started and the outcome stayed unknown, as a send that timed out. */
    private UUID uncertain(long workspaceId, FeedbackSendAction operation, String lane, String idempotencyKey) {
        UUID id = enqueued(workspaceId, operation, lane, idempotencyKey);
        var claim = store.claim(id, LEASE).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ZERO, () -> true, () -> true))
                .isTrue();
        assertThat(store.settle(claim, new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED), ignored -> {}))
                .isPresent();
        return id;
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.sql("""
                SELECT state, stop_reason, write_started_at, ended_at, lane_key, idempotency_key, kind, operation,
                       uncertainty_resolution
                FROM agent_action WHERE id = :id
                """).param("id", id).query().singleRow();
    }

    private static Map<String, @Nullable Object> with(Map<String, @Nullable Object> row, String resolution) {
        Map<String, @Nullable Object> changed = new HashMap<>(row);
        changed.put("uncertainty_resolution", resolution);
        return changed;
    }
}
