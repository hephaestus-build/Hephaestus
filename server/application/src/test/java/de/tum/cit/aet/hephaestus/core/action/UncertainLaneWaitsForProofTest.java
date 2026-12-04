package de.tum.cit.aet.hephaestus.core.action;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.JsonNodeFactory;

class UncertainLaneWaitsForProofTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final ActionAdmission ADMISSION = new ActionAdmission("{\"DELIVER_FEEDBACK\":\"$\"}");

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionStore store;

    @Autowired
    private WorkspaceRepository workspaces;

    private long workspace;
    private String lane;

    @BeforeEach
    void createWorkspace() {
        workspace = Objects.requireNonNull(workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                        "lane-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());
        lane = "work-target:" + workspace + ":github:123#31";
    }

    @Test
    void aTimeoutDoesNotAdvanceTheLaneAndItsRecheckCanPassNewerWork() {
        UUID uncertain = timeout();
        UUID newer = enqueue(null);
        UUID recheck = enqueue(uncertain);

        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
        var claim = store.claim(recheck, LEASE, ADMISSION).orElseThrow();
        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
        store.settle(recheck, claim.epoch(), new ActionResult.Done(null), ignored -> {});
        assertThat(store.claim(newer, LEASE, ADMISSION)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(UncertaintyResolution.class)
    void durableProofOrExplicitReconciliationAdvancesTheLane(UncertaintyResolution proof) {
        UUID uncertain = timeout();
        UUID newer = enqueue(null);

        assertThat(actions.resolveUncertainty(workspace, uncertain, proof)).isTrue();
        assertThat(actions.resolveUncertainty(workspace, uncertain, proof)).isFalse();
        assertThat(store.claim(newer, LEASE, ADMISSION)).isPresent();
    }

    @Test
    void aProviderRefusalThatProvesNoWriteCanEndTheHead() {
        UUID older = enqueue(null);
        UUID newer = enqueue(null);
        var claim = store.claim(older, LEASE, ADMISSION).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ZERO, () -> true, () -> true)).isTrue();
        store.settle(older, claim.epoch(), new ActionResult.Failed(ActionStopReason.REJECTED), ignored -> {});

        assertThat(store.claim(newer, LEASE, ADMISSION)).isPresent();
    }

    private UUID timeout() {
        UUID older = enqueue(null);
        var claim = store.claim(older, LEASE, ADMISSION).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ZERO, () -> true, () -> true)).isTrue();
        store.settle(older, claim.epoch(), new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED), ignored -> {});
        return older;
    }

    private UUID enqueue(@Nullable UUID reconciles) {
        var payload = JsonNodeFactory.instance.objectNode();
        if (reconciles != null) payload.put("reconciles", reconciles.toString());
        return actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.DELIVER_FEEDBACK, workspace, lane, "work:" + UUID.randomUUID(), payload, null, 3, null, null));
    }
}
