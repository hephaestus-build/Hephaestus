package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.runtime.MentorHistory.EraseSession;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.springframework.context.ApplicationEventPublisher;

@Tag("integration")
class MentorHistoryErasureIntegrationTest implements IdempotentListenerIntegrationTest<MentorHistory, EraseSession> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"state\":\"canceled\"}}");
    private final MentorHistory listener = new MentorHistory(
            mock(MentorAbsorption.class),
            requests.runtime(),
            mock(SessionRecordRepository.class),
            mock(OwnerScope.class),
            mock(ApplicationEventPublisher.class),
            mock(CopyEnds.class),
            mock(EventPublicationStore.class));
    private long subject;

    @Override
    public Events<EraseSession> newEvents() {
        subject++;
        return new Events<>(new EraseSession(11, "mentor:11/" + subject), new EraseSession(11, "work:" + subject));
    }

    @Override
    public void deliver(EraseSession event) {
        listener.erase(event);
    }

    @Override
    public Object stateAfter(Events<EraseSession> events) {
        return List.of(
                requests.takenBy(events.first().address()),
                requests.takenBy(events.second().address()));
    }
}
