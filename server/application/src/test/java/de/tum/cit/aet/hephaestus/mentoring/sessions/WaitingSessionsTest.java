package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class WaitingSessionsTest {
    private final SessionRecordRepository sessions = mock();
    private final RuntimeClient runtime = mock();
    private final WaitingSessions waiting = new WaitingSessions(
            sessions, runtime, new TransactionTemplate(mock(PlatformTransactionManager.class)), mock(), mock(), mock());

    @Test
    void shouldClearOnlyTheWaitThatTheRuntimeAcknowledged() {
        var row = mock(SessionRecordRepository.Waiting.class);
        var id = UUID.randomUUID();
        when(row.getAddress()).thenReturn("shared:42");
        when(row.getModelWait()).thenReturn(id);
        when(sessions.waiting(3)).thenReturn(List.of(row));
        var request =
                PersonalSessionOperations.body("shared:42").put("op", "resume").put("generation", 1);
        when(runtime.post("control", 3, "session:shared:42", "system", id.toString(), request))
                .thenThrow(new IllegalStateException("unavailable"))
                .thenReturn(JsonNodeFactory.instance
                        .objectNode()
                        .put("ok", true)
                        .set("value", JsonNodeFactory.instance.objectNode()));
        assertThatThrownBy(() -> waiting.onChange(new SessionWaits.Changed(3)))
                .isInstanceOf(IllegalStateException.class);
        verify(sessions, never()).resumed(eq(3L), any(), any());
        waiting.onResume(new WorkspaceResumedEvent(3));
        verify(sessions).resumed(3, "shared:42", id);
    }
}
