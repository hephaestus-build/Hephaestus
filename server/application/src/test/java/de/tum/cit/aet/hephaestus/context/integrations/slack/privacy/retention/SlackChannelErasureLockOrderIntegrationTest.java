package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * #5248: a Slack channel erasure against a writer that shares the context fence, in both orders ({@link ConversationErasureInterleavings}).
 * The erasure holds the workspace's context fence from before it selects what they copied until it commits.
 */
class SlackChannelErasureLockOrderIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final int ROUNDS = 3;

    @Autowired
    private SlackChannelErasure erasure;

    @Autowired
    private SlackDataEraser workspaceErasure;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConversationContextFence contextFence;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /**
     * A handoff during the erasure is refused and holds nothing. An erasure waits for a handoff in flight, so what the
     * handoff wrote is committed when the erasure selects.
     */
    @Test
    void shouldRefuseAHandoffDuringAChannelErasureAndLetTheErasureWaitForAHandoffInFlight() {
        long workspaceId = ThreadLocalRandom.current().nextLong(2_000_000, 3_000_000);
        var handedOff = new AtomicBoolean();
        var handoffXid = new AtomicLong();
        var erasedAfterHandoff = new AtomicBoolean();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    erasure.erase(workspaceId, "C-ERASED", Instant.now(), EventSteps.untracked());
                    erasedAfterHandoff.set(committed(handoffXid.get()));
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    boolean shared = contextFence.tryShare(workspaceId);
                    handedOff.set(shared);
                    if (!shared) return;
                    handoffXid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT txid_current()", Long.class)));
                    hold.run();
                }),
                order -> {
                    if (order == Order.ERASER_FIRST) {
                        assertThat(handedOff)
                                .as("a handoff during the erasure is refused")
                                .isFalse();
                    } else {
                        assertThat(handedOff).as("the handoff came first").isTrue();
                        assertThat(erasedAfterHandoff)
                                .as("the erasure selects after the handoff committed")
                                .isTrue();
                    }
                    handedOff.set(false);
                    handoffXid.set(0);
                    erasedAfterHandoff.set(false);
                });
    }

    /**
     * A workspace purge locks the workspace row, then runs the Slack workspace erasure, which takes the context fence. A
     * writer that already shares the fence, such as a new review, inserts a row whose foreign key takes {@code FOR KEY
     * SHARE} on the same row. The purge's lock ({@code PESSIMISTIC_WRITE}) must not conflict with it, or the writer waits
     * on the purge while the purge waits on the fence. In both orders, both sides end.
     */
    @Test
    void shouldLetAWriterInsertItsRowWhileAWorkspacePurgeWaitsForTheContextFence() {
        long workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                        "slack-purge-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());
        var handedOff = new AtomicBoolean();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    assertThat(workspaces.findByIdForUpdate(workspaceId)).isPresent();
                    workspaceErasure.eraseWorkspace(workspaceId);
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    boolean shared = contextFence.tryShare(workspaceId);
                    handedOff.set(shared);
                    if (!shared) return;
                    hold.run();
                    // The foreign-key check of the insert.
                    jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR KEY SHARE", workspaceId);
                }),
                order -> {
                    if (order == Order.ERASER_FIRST)
                        assertThat(handedOff)
                                .as("a handoff during the erasure is refused")
                                .isFalse();
                    else assertThat(handedOff).as("the handoff came first").isTrue();
                    handedOff.set(false);
                });
    }

    /** Whether the transaction committed, as PostgreSQL records it: the eraser reads it right after it holds the fence. */
    private boolean committed(long xid) {
        return xid != 0 && "committed".equals(jdbc.queryForObject("SELECT txid_status(?)", String.class, xid));
    }
}
