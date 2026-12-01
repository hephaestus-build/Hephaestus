package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.conversation.metrics.ConversationMetrics;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** #5523: an eraser outside the conversation module takes the context fence, and the practices eraser checks it. */
class ConversationContextLocksIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ConversationContextLocks locks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry registry;

    /**
     * Case 2-U: PostgreSQL shows the key's high half unsigned, so a key whose hash is negative must match as well. The
     * hold is timed when its transaction ends.
     */
    @Test
    void shouldFindTheExclusiveHoldWhetherTheKeyHashesNegativeOrPositive() {
        long negative = workspaceWhoseKeyHashesNegative(true);
        long positive = workspaceWhoseKeyHashesNegative(false);
        long holdsBefore = holds();

        transactions.executeWithoutResult(status -> {
            locks.exclude(List.of(positive, negative));
            locks.requireExcluded(negative);
            locks.requireExcluded(positive);
        });

        assertThat(holds()).isGreaterThan(holdsBefore);
    }

    /** A shared hold, as a turn's handoff takes it, or another workspace's hold, does not let an eraser go on. */
    @Test
    void shouldRefuseAnEraserThatHoldsNoExclusiveFenceOfItsWorkspace() {
        long workspace = workspaceWhoseKeyHashesNegative(true);
        long other = workspaceWhoseKeyHashesNegative(false);

        transactions.executeWithoutResult(status -> {
            assertThatThrownBy(() -> locks.requireExcluded(workspace)).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject(
                            "SELECT pg_try_advisory_xact_lock_shared(hashtextextended(?, 0))",
                            Boolean.class,
                            "conversation-context:" + workspace))
                    .isTrue();
            locks.exclude(List.of(other));
            assertThatThrownBy(() -> locks.requireExcluded(workspace)).isInstanceOf(IllegalStateException.class);
        });
    }

    private long workspaceWhoseKeyHashesNegative(boolean negative) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                SELECT n FROM generate_series(9000000, 9001000) n
                WHERE (hashtextextended('conversation-context:' || n, 0) < 0) = ? LIMIT 1
                """,
                Long.class,
                negative));
    }

    private long holds() {
        return registry.get(ConversationMetrics.CONTEXT_FENCE_HOLD).timer().count();
    }
}
