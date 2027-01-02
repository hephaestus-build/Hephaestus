package de.tum.cit.aet.hephaestus.accounts.audit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WorkspaceElevationRecorderTest extends BaseUnitTest {

    @Test
    void shouldDeduplicateOnlyWithinTheSameAccountAndWorkspace() {
        AuthEventWriter writer = mock(AuthEventWriter.class);
        when(writer.write(any())).thenReturn(true);
        var recorder = new WorkspaceElevationRecorder(new AuthEventLogger(writer, _ -> 86L), _ -> 86L);

        recorder.record(42L, 7L);
        recorder.record(42L, 7L);
        recorder.record(42L, 8L);
        recorder.record(43L, 7L);

        verify(writer, times(3)).write(any());
    }

    @Test
    void shouldRecordANewGrantForTheSameAdministratorAndTeam() {
        AuthEventWriter writer = mock(AuthEventWriter.class);
        when(writer.write(any())).thenReturn(true);
        var grant = new AtomicLong(86);
        var recorder = new WorkspaceElevationRecorder(new AuthEventLogger(writer, _ -> grant.get()), _ -> grant.get());
        recorder.record(42L, 7L);
        grant.incrementAndGet();
        recorder.record(42L, 7L);
        verify(writer, times(2)).write(any());
    }

    @Test
    void shouldRecordAgainWhenTheFirstWriteWasLost() {
        AuthEventWriter writer = mock(AuthEventWriter.class);
        when(writer.write(any())).thenReturn(false, true);
        var recorder = new WorkspaceElevationRecorder(new AuthEventLogger(writer, _ -> 86L), _ -> 86L);

        recorder.record(42L, 7L);
        recorder.record(42L, 7L);
        recorder.record(42L, 7L);

        // A lost row must not claim the window: the second call retries, the third rides the write
        // that succeeded.
        verify(writer, times(2)).write(any());
    }
}
