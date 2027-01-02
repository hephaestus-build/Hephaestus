package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionSubject;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import org.junit.jupiter.api.Tag;

/** A session takes over a person's account in its notes, and then erases the person. */
@Tag("integration")
class SessionSubjectsChangeIntegrationTest
        implements IdempotentListenerIntegrationTest<SessionSubjects, SessionSubject> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"position\":1}}");
    private long item;

    @Override
    public Events<SessionSubject> newEvents() {
        item++;
        return new Events<>(
                SessionSubject.claimed(11, "shared:" + item, "tool:80", "8"),
                SessionSubject.erased(11, "shared:" + item, "8"));
    }

    @Override
    public void deliver(SessionSubject event) {
        new SessionSubjects(requests.runtime(), Clock.systemUTC(), mock(CopyEnds.class)).change(event);
    }

    @Override
    public Object stateAfter(Events<SessionSubject> events) {
        return requests.takenBy(events.first().session());
    }
}
