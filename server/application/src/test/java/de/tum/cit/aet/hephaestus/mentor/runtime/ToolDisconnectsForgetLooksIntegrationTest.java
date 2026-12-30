package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.runtime.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A workspace erases a channel, collects it again, and erases it again. */
@Tag("integration")
class ToolDisconnectsForgetLooksIntegrationTest
        implements IdempotentListenerIntegrationTest<ToolDisconnects, ForgetLooks> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"position\":1}}");
    private long subject;

    private static ForgetLooks event(long workspace, String at) {
        return new ForgetLooks(UUID.randomUUID(), workspace, Instant.EPOCH, Instant.parse(at));
    }

    @Override
    public Events<ForgetLooks> newEvents() {
        subject++;
        return new Events<>(event(subject, "2026-01-01T00:00:00Z"), event(subject, "2026-01-02T00:00:00Z"));
    }

    @Override
    public void deliver(ForgetLooks event) {
        var sessions = mock(SessionRecordRepository.class);
        when(sessions.findAddresses(anyLong())).thenReturn(List.of("mentor:" + event.workspaceId() + "/7"));
        new ToolDisconnects(
                        requests.runtime(),
                        sessions,
                        mock(OwnerScope.class),
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
                        mock(ApplicationEventPublisher.class),
                        Clock.systemUTC())
                .forget(event);
    }

    @Override
    public Object stateAfter(Events<ForgetLooks> events) {
        return requests.takenBy("mentor:" + events.first().workspaceId() + "/7");
    }
}
