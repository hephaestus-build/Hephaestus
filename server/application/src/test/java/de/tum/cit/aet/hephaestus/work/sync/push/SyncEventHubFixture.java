package de.tum.cit.aet.hephaestus.work.sync.push;

import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/** Builds the hub of the shared test application, which waits a tenth of the usual time for more changes. */
public final class SyncEventHubFixture {
    public static final Duration COALESCE_WINDOW = Duration.ofMillis(100);

    private SyncEventHubFixture() {}

    public static SyncEventHub withShortWindow(
            ObjectMapper objectMapper, MeterRegistry meterRegistry, StandingWorkspaceAccess standingAccess) {
        return new SyncEventHub(
                objectMapper,
                meterRegistry,
                standingAccess,
                COALESCE_WINDOW,
                () -> new SseEmitter(Duration.ofMinutes(30).toMillis()));
    }
}
