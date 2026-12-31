package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.mentoring.together.SessionSubject;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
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
    private final CopyEnds copies;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void change(SessionSubject event) {
        String id = event.id().toString();
        var input = JsonNodeFactory.instance.objectNode().put("subject", event.subject());
        if (event.now() == null) {
            input.put("kind", "erase");
            // The export of another person can hold notes about this one.
            Long account = Sessions.personOf(event.workspaceId(), event.session());
            if (account != null) copies.endExports(account);
        } else input.put("kind", "rename").put("now", event.now());
        try {
            MentorOperations.tell(
                    runtime.requireClient(), event.workspaceId(), event.session(), id, clock.instant(), input);
        } catch (ResponseStatusException failure) {
            if (!MentorOperations.erased(failure)) throw failure;
        }
    }
}
