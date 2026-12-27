package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunNotifications;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxClaims;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One server whose slots for review sandboxes are all in use. It hears of no queued run, and its next regular pass is an
 * hour away, so after its first pass only a freed slot starts another one.
 */
@DisplayName("The passes of the sandbox dispatch Integration")
class SandboxDispatchPassesIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicInteger wakes = new AtomicInteger();
    private final SandboxClaims claims = mock(SandboxClaims.class);
    private AgentSandboxes sandboxes;
    private SandboxDispatcher dispatcher;
    private SandboxDispatchConfiguration.DispatchPasses passes;
    private long workspace;
    private AgentSandboxes.LiveSandbox running;
    private String waiting;

    @BeforeEach
    void fillTheSlotsAndStart() {
        workspace = workspaces
                .save(TestEntities.activeWorkspace("passes-" + UUID.randomUUID()))
                .getId();
        sandboxes = server();
        running = sandboxes.ensure(workspace, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        waiting = "review:" + UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, waiting, null));

        var review = mock(SandboxRunKind.class);
        when(review.kind()).thenReturn(AgentRunKind.REVIEW);
        when(review.sandbox()).thenReturn(AgentSandboxKind.REVIEW);
        dispatcher =
                new SandboxDispatcher(
                        sandboxes,
                        runs,
                        List.of(review),
                        // The dispatch counts and offers the work of every workspace. Sandboxes of other tests fill
                        // their own slots, and their runs are not admitted.
                        Map.of(AgentSandboxKind.REVIEW, sandboxes.live(AgentSandboxKind.REVIEW)),
                        () -> {},
                        kinds -> due -> due.run().workspaceId() == workspace,
                        new SimpleMeterRegistry()) {
                    @Override
                    public void wake() {
                        wakes.incrementAndGet();
                        super.wake();
                    }
                };
        passes = new SandboxDispatchConfiguration.DispatchPasses(
                dispatcher, mock(AgentRunNotifications.class), sandboxes, Duration.ofHours(1));
        passes.onApplicationEvent(mock(ApplicationReadyEvent.class));
        await().untilAsserted(
                        () -> assertThat(wakes).as("the pass at the start").hasValue(1));
    }

    @AfterEach
    void stop() {
        passes.destroy();
        dispatcher.destroy();
    }

    private AgentSandboxes server() {
        return SandboxOwnerFixtures.owner(
                beans, new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())), runs, claims);
    }

    private int rowsOf(AgentSandboxes.LiveSandbox sandbox) {
        return requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM agent_sandbox WHERE id = ?", Integer.class, sandbox.id()));
    }

    @Test
    void shouldStartTheWaitingReviewWhenTheSandboxBeforeItIsGone() {
        assertThat(sandboxes.hasLive(workspace, waiting)).isFalse();

        sandboxes.release(workspace, running.id());

        assertThat(wakes).hasValue(2);
        await().untilAsserted(
                        () -> assertThat(sandboxes.hasLive(workspace, waiting)).isTrue());
    }

    @Test
    void shouldAskForNoPassUntilTheClaimIsGone() {
        doThrow(new IllegalStateException("the API refused the delete"))
                .when(claims)
                .delete(anyString());
        assertThatThrownBy(() -> sandboxes.release(workspace, running.id())).isInstanceOf(IllegalStateException.class);
        assertThat(wakes).as("the sandbox still occupies its slot").hasValue(1);

        doNothing().when(claims).delete(anyString());
        sandboxes.release(workspace, running.id());
        assertThat(wakes).hasValue(2);
    }

    @Test
    void shouldLeaveThePassToTheServerThatDeletedTheSandbox() {
        var otherServer = server();
        // The other server finishes the same deletion while this one still waits for the claim to go.
        doAnswer(first -> {
                    doNothing().when(claims).delete(anyString());
                    otherServer.release(workspace, running.id());
                    return null;
                })
                .when(claims)
                .delete(anyString());

        sandboxes.release(workspace, running.id());

        assertThat(rowsOf(running)).isZero();
        assertThat(wakes).hasValue(1);
    }

    @Test
    void shouldStillDeleteASandboxWhileTheServerStops() {
        dispatcher.destroy();

        sandboxes.release(workspace, running.id());

        assertThat(rowsOf(running)).isZero();
    }
}
