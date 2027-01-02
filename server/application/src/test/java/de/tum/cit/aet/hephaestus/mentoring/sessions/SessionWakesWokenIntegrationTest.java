package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveryFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import org.junit.jupiter.api.Tag;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The runtime keeps each wake of a session once, by its ID. */
@Tag("integration")
class SessionWakesWokenIntegrationTest implements IdempotentListenerIntegrationTest<SessionWakes, SessionWoken> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"position\":1}}");
    private long subject;

    @Override
    public Events<SessionWoken> newEvents() {
        subject++;
        return new Events<>(new SessionWoken(11, "shared:" + subject), new SessionWoken(11, "shared:" + subject));
    }

    @Override
    public void deliver(SessionWoken event) {
        var workspaces = mock(WorkspaceLocks.class);
        when(workspaces.holdActive(anyLong())).thenReturn(true);
        new SessionWakes(
                        requests.client,
                        mock(PersonalSessionAbsorption.class),
                        mock(Members.class),
                        workspaces,
                        mock(Removals.class),
                        mock(SessionRecordRepository.class),
                        mock(OwnerScope.class),
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
                        Clock.systemUTC(),
                        SessionDeliveryFixtures.deliveries(new JsonMapper()),
                        mock(),
                        mock())
                .wake(event);
    }

    @Override
    public Object stateAfter(Events<SessionWoken> events) {
        return requests.takenBy(events.first().session());
    }
}
