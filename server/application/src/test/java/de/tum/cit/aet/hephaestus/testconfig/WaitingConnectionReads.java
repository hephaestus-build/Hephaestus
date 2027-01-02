package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.sync.api.ConnectionSync;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.test.util.AopTestUtils;

/**
 * The reads that connections asked for and whose publication is still open. The monitoring executor of
 * {@link TestAsyncConfiguration} drops each task, so a test starts such a read itself. That leaves the publication open.
 */
@RequiredArgsConstructor
public class WaitingConnectionReads {
    private final JdbcTemplate jdbc;
    private final EventSerializer serializer;
    private final ConnectionSync sync;

    public List<ConnectionAccessRestoredEvent> of(long workspaceId) {
        return jdbc
                .queryForList(
                        """
                        SELECT serialized_event FROM event_publication WHERE event_type = ? AND completion_date IS NULL
                        AND listener_id LIKE ?
                        AND (serialized_event::jsonb ->> 'workspaceId')::bigint = ? ORDER BY publication_date
                        """,
                        String.class,
                        ConnectionAccessRestoredEvent.class.getName(),
                        ConnectionSync.class.getName() + ".on(%",
                        workspaceId)
                .stream()
                .map(event ->
                        serializer.deserialize(Objects.requireNonNull(event), ConnectionAccessRestoredEvent.class))
                .toList();
    }

    /** The reads of what a connection missed while its webhooks or its credential did not work. */
    public List<ConnectionAccessRestoredEvent> afterAGap(long workspaceId) {
        return of(workspaceId).stream()
                .filter(event -> !event.initial() && event.readAfter() != null)
                .toList();
    }

    /** Calls the listener itself, because its proxy gives the work to the executor that drops it. */
    public void start(ConnectionAccessRestoredEvent event) {
        ConnectionSync listener = AopTestUtils.getUltimateTargetObject(sync);
        listener.on(event);
    }
}
