package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The events that a listener has not told yet. A failed one waits for its next try, and a failed last try waits for an
 * operator. An export does not wait: it tells its own session first. The publication stays for the other sessions.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OpenEnds {
    private final PersonalSessionRuntime runtime;
    private final EventPublicationStore publications;
    private final CopyEnds copies;

    /** Tells the session everything that is open, and gives the publications that it knows now. */
    public Set<UUID> tell(SessionRecord session) {
        var open = open(session);
        for (var event : open.values())
            SessionEnds.tell(
                    runtime,
                    session.getWorkspaceId(),
                    session.getAddress(),
                    SessionEnds.of(event, session.getAddress(), copies.until()));
        return open.keySet();
    }

    /** Whether an event came that the session was not told. */
    public boolean cameAfter(SessionRecord session, Set<UUID> told) {
        return !told.containsAll(open(session).keySet());
    }

    private Map<UUID, Object> open(SessionRecord session) {
        return publications.open(session.getWorkspaceId(), SessionEnds.EVENTS);
    }
}
