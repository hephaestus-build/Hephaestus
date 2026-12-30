package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.runtime.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A workspace connects a tool twice, and disconnects it twice. */
@Tag("integration")
class ToolDisconnectsForgetIntegrationTest implements IdempotentListenerIntegrationTest<ToolDisconnects, ForgetTool> {
    private final RuntimeRequests requests = new RuntimeRequests("{\"ok\":true,\"value\":{\"position\":1}}");
    private long subject;

    private static ForgetTool event(long workspace, String at) {
        return new ForgetTool(UUID.randomUUID(), workspace, "T", Instant.parse(at));
    }

    @Override
    public Events<ForgetTool> newEvents() {
        subject++;
        return new Events<>(event(subject, "2026-01-01T00:00:00Z"), event(subject, "2026-01-02T00:00:00Z"));
    }

    @Override
    public void deliver(ForgetTool event) {
        var sessions = mock(SessionRecordRepository.class);
        when(sessions.findMentors(anyLong())).thenReturn(List.of("mentor:" + event.workspaceId() + "/7"));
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
    public Object stateAfter(Events<ForgetTool> events) {
        return requests.takenBy("mentor:" + events.first().workspaceId() + "/7");
    }
}
