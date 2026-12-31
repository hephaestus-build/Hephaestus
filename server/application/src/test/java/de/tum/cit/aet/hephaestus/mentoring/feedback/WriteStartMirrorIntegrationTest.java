package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The first write of a copy on the work starts the action and the copies it writes in one transaction (#4995): a
 * process that stops inside that transaction leaves neither started, and an action that cannot start leaves its copies
 * unfenced.
 */
class WriteStartMirrorIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    DataSource dataSource;

    @Test
    void shouldStartTheActionAndItsCopiesInOneCommitWhenTheFirstWriteFences() {
        prepare(false);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        UUID copyId = children().getFirst().getId();
        var during = new AtomicReference<@Nullable Map<String, Boolean>>();

        assertThat(owner.fence().beginWrite(() -> {
                    boolean fenced =
                            transactions.fence(workspace.getId(), feedbackId, owner, List.of(copyId), List.of());
                    during.set(committed(owner.id(), copyId));
                    return fenced;
                }))
                .isTrue();

        assertThat(during.get()).containsEntry("action", false).containsEntry("copy", false);
        assertThat(committed(owner.id(), copyId)).containsEntry("action", true).containsEntry("copy", true);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
    }

    @Test
    void shouldLeaveNothingStartedWhenTheFirstWriteTransactionFails() {
        prepare(false);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        UUID copyId = children().getFirst().getId();

        assertThatThrownBy(() -> owner.fence().beginWrite(() -> {
                    assertThat(transactions.fence(workspace.getId(), feedbackId, owner, List.of(copyId), List.of()))
                            .isTrue();
                    throw new IllegalStateException("The process stopped after the copy fence.");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The process stopped after the copy fence.");

        assertThat(committed(owner.id(), copyId)).containsEntry("action", false).containsEntry("copy", false);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldLeaveTheCopiesUnfencedWhenTheActionCannotStartAfterTheirFence() {
        prepare(false);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        UUID copyId = children().getFirst().getId();

        assertThat(owner.fence().beginWrite(() -> {
                    boolean fenced =
                            transactions.fence(workspace.getId(), feedbackId, owner, List.of(copyId), List.of());
                    // The deadline passes between the copies' fence and the action's start.
                    jdbc.update(
                            "UPDATE agent_action SET expires_at = clock_timestamp() - interval '1 second' WHERE id = ?",
                            owner.id());
                    return fenced;
                }))
                .isFalse();

        assertThat(committed(owner.id(), copyId)).containsEntry("action", false).containsEntry("copy", false);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
    }

    /** Whether the action's and the copy's write starts are committed, read on a connection of its own. */
    private Map<String, Boolean> committed(UUID actionId, UUID copyId) {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement(
                        "SELECT (SELECT write_started_at IS NOT NULL FROM agent_action WHERE id = ?) AS action,"
                                + " (SELECT write_started_at IS NOT NULL FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) p ON p.owner_id=c.feedback_id WHERE c.id = ?) AS copy")) {
            statement.setObject(1, actionId);
            statement.setObject(2, copyId);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return Map.of("action", rows.getBoolean("action"), "copy", rows.getBoolean("copy"));
            }
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
