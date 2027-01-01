package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionAbsorption.Transfer;
import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Tag;

/** One personal session takes in the conversations of two others. */
@Tag("integration")
class PersonalSessionAbsorptionTransferIntegrationTest
        implements IdempotentListenerIntegrationTest<PersonalSessionAbsorption, Transfer> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"state\":\"finished\"}}");
    private final PersonalSessionAbsorption listener =
            new PersonalSessionAbsorption(requests.runtime(), mock(EventPublicationStore.class));
    private long subject;

    @Override
    public Events<Transfer> newEvents() {
        subject += 10;
        return new Events<>(new Transfer(11, subject + 1, subject), new Transfer(11, subject + 2, subject));
    }

    @Override
    public void deliver(Transfer event) {
        listener.transfer(event);
    }

    @Override
    public Object stateAfter(Events<Transfer> events) {
        return List.of(
                requests.takenBy("personal:11/" + events.first().target()),
                requests.takenBy("personal:11/" + events.first().source()),
                requests.takenBy("personal:11/" + events.second().source()));
    }
}
