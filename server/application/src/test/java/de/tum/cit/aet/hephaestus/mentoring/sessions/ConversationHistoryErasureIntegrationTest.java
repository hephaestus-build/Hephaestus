package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.ConversationHistory;
import de.tum.cit.aet.hephaestus.mentoring.privacy.sessions.ConversationHistory.EraseSession;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.springframework.context.ApplicationEventPublisher;

@Tag("integration")
class ConversationHistoryErasureIntegrationTest
        implements IdempotentListenerIntegrationTest<ConversationHistory, EraseSession> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"state\":\"canceled\"}}");
    private final ConversationHistory listener = new ConversationHistory(
            mock(PersonalSessionAbsorption.class),
            requests.runtime(),
            mock(SessionRecordRepository.class),
            mock(OwnerScope.class),
            mock(ApplicationEventPublisher.class),
            mock(CopyEnds.class),
            mock(OpenEnds.class));
    private long subject;

    @Override
    public Events<EraseSession> newEvents() {
        subject++;
        return new Events<>(new EraseSession(11, "personal:11/" + subject), new EraseSession(11, "shared:" + subject));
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
