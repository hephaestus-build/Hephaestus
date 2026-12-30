package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.together.SessionSubject;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/** Erases or renames a person or a tool account in the notes and the journal of a session. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionSubjects {
    private final MentorRuntime runtime;
    private final Clock clock;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void change(SessionSubject event) {
        String id = event.id().toString();
        var input = JsonNodeFactory.instance.objectNode().put("subject", event.subject());
        if (event.now() == null) input.put("kind", "erase");
        else input.put("kind", "rename").put("now", event.now());
        try {
            MentorOperations.value(runtime.requireClient()
                    .post(
                            "event",
                            event.workspaceId(),
                            "session:" + event.session(),
                            "system",
                            1,
                            event.session().startsWith("mentor:") ? "PERSONAL" : "OPERATIONAL",
                            id,
                            MentorOperations.envelope(event.session(), "event", id, id, clock.instant(), input)));
        } catch (ResponseStatusException failure) {
            // The session is erased.
            if (failure.getStatusCode() != HttpStatus.FORBIDDEN) throw failure;
        }
    }
}
