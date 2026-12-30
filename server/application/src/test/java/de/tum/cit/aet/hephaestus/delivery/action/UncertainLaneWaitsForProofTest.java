package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendAdapter;

import static de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport.fixtureScope;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.node.JsonNodeFactory;

class UncertainLaneWaitsForProofTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final ActionAdmission ADMISSION = new ActionAdmission("{\"WORK_COMMENT\":\"$\"}");

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionStore store;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcClient jdbc;

    private long workspace;
    private String lane;

    @BeforeEach
    void createWorkspace() {
        workspace = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace(
                        "lane-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());
        lane = "work-target:" + workspace + ":github:123#31";
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTimeoutHoldsNewerWorkAndRecheckCanRunInEitherEnqueueOrder(boolean newerFirst) {
        UUID uncertain = timeout();
        UUID first = enqueue(newerFirst ? null : uncertain);
        UUID second = enqueue(newerFirst ? uncertain : null);
        UUID newer = newerFirst ? first : second;
        UUID recheck = newerFirst ? second : first;

        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
        var claim = store.claim(recheck, LEASE, ADMISSION).orElseThrow();
        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
        assertThat(store.settle(claim, new ActionResult.Done(null), ignored -> {}))
                .isPresent();
        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(UncertaintyResolution.class)
    void durableProofOrExplicitReconciliationAdvancesTheLane(UncertaintyResolution proof) {
        UUID uncertain = timeout();
        UUID newer = enqueue(null);

        assertThat(actions.resolveUncertainty(workspace, uncertain, proof)).isTrue();
        var laterProof =
                proof == UncertaintyResolution.ABSENT ? UncertaintyResolution.FOUND : UncertaintyResolution.ABSENT;
        assertThat(actions.resolveUncertainty(workspace, uncertain, laterProof)).isFalse();
        assertThat(jdbc.sql("""
                SELECT state, stop_reason, uncertainty_resolution
                FROM agent_action WHERE workspace_id = :workspace AND id = :id
                """)
                        .param("workspace", workspace)
                        .param("id", uncertain)
                        .query()
                        .singleRow())
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "WRITE_UNCONFIRMED")
                .containsEntry("uncertainty_resolution", proof.name());
        assertThat(store.claim(newer, LEASE, ADMISSION)).isPresent();
    }

    /** Nobody knows whether a removal that timed out arrived, and a new post does not need the answer. */
    @ParameterizedTest
    @EnumSource(FeedbackSendAction.class)
    void onlyAnUncertainRemovalLetsNewerWorkPass(FeedbackSendAction operation) {
        timeout(operation);
        UUID newer = enqueue(null);

        assertThat(store.claim(newer, LEASE, ADMISSION).isPresent()).isEqualTo(operation == FeedbackSendAction.RETRACT);
    }

    @Test
    void aProviderRefusalThatProvesNoWriteCanEndTheHead() {
        UUID older = enqueue(null);
        UUID newer = enqueue(null);
        var claim = store.claim(older, LEASE, ADMISSION).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ZERO, () -> true, () -> true))
                .isTrue();
        assertThat(store.settle(claim, new ActionResult.Failed(ActionStopReason.REJECTED), ignored -> {}))
                .isPresent();

        assertThat(store.claim(newer, LEASE, ADMISSION)).isPresent();
    }

    private UUID timeout() {
        return timeout(FeedbackSendAction.POST);
    }

    private UUID timeout(FeedbackSendAction operation) {
        UUID older = enqueue(operation, null);
        var claim = store.claim(older, LEASE, ADMISSION).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ZERO, () -> true, () -> true))
                .isTrue();
        assertThat(store.settle(claim, new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED), ignored -> {}))
                .isPresent();
        return older;
    }

    private UUID enqueue(@Nullable UUID reconciles) {
        return enqueue(FeedbackSendAction.POST, reconciles);
    }

    private UUID enqueue(FeedbackSendAction operation, @Nullable UUID reconciles) {
        var payload = JsonNodeFactory.instance.objectNode();
        if (reconciles != null) payload.put("reconciles", reconciles.toString());
        return actions.enqueue(ActionRequest.keyedByIdempotency(
                FeedbackSendAdapter.KIND,
                workspace,
                lane,
                "work:" + UUID.randomUUID(),
                payload,
                new ActionRequest.Options(null, 3, null, null, fixtureScope(operation), operation)));
    }
}
