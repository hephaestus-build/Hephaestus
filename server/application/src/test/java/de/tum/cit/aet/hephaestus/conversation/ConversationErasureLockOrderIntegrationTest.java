package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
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
        var handoffCommitted = new AtomicBoolean();
        var erasedAfterHandoff = new AtomicBoolean();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    fence.exclude(List.of(workspaceId));
                    erasedAfterHandoff.set(handoffCommitted.get());
                    hold.run();
                    changes.changed(workspaceId);
                }),
                hold -> {
                    transactions.executeWithoutResult(status -> {
                        boolean shared = conversations.tryShareContext(workspaceId);
                        handedOff.set(shared);
                        if (shared) hold.run();
                    });
                    handoffCommitted.set(handedOff.get());
                },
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
                    handoffCommitted.set(false);
                    erasedAfterHandoff.set(false);
                });
    }
}
