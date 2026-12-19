package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One row per lock-order pair of an erasure and a turn's handoff ({@code docs/contributor/transactions.mdx} § 6). Each
 * row runs both sides at a meeting point, in both orders, and repeats ({@link ConversationErasureInterleavings}). The
 * gateway's own rows, with a claimed sandbox, are in {@code TurnSandboxRunKindIntegrationTest}.
 */
class ConversationErasureLockOrderIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final int ROUNDS = 3;

    @Autowired
    private ConversationContextFence fence;

    @Autowired
    private ConversationContextChanges changes;

    @Autowired
    private ConversationAccess conversations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * An erasure holds the context fence of its workspace while it selects and redacts, then revokes. A handoff that
     * comes while it holds the fence is refused at once and holds nothing. A handoff that came first commits before the
     * erasure selects.
     */
    @Test
    void shouldRefuseAHandoffDuringAnErasureAndLetAnErasureWaitForAHandoffInFlight() {
        long workspaceId = ThreadLocalRandom.current().nextLong(1_000_000, 2_000_000);
        var handedOff = new AtomicBoolean();
        var handoffXid = new AtomicLong();
        var erasedAfterHandoff = new AtomicBoolean();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    fence.exclude(List.of(workspaceId));
                    erasedAfterHandoff.set(committed(handoffXid.get()));
                    hold.run();
                    changes.changed(workspaceId);
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    boolean shared = conversations.tryShareContext(workspaceId);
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

    /** Whether the transaction committed, as PostgreSQL records it: the eraser reads it right after it holds the fence. */
    private boolean committed(long xid) {
        return xid != 0 && "committed".equals(jdbc.queryForObject("SELECT txid_status(?)", String.class, xid));
    }
}
