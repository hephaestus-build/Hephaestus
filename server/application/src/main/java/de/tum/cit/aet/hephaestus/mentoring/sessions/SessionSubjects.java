package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionSubject;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Erases or renames a person or a tool account in the notes and the journal of a session. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionSubjects {
    private final PersonalSessionRuntime runtime;
    private final Clock clock;
    private final CopyEnds copies;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void change(SessionSubject event) {
        if (event.now() == null) {
            // The export of another person can hold notes about this one.
            Long account = Sessions.personOf(event.workspaceId(), event.session());
            if (account != null) copies.endExports(account);
        }
        SessionEnds.tell(
                runtime, event.workspaceId(), event.session(), SessionEnds.of(event, event.session(), clock.instant()));
    }
}
