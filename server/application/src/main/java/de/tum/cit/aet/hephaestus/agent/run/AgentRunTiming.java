package de.tum.cit.aet.hephaestus.agent.run;

import de.tum.cit.aet.hephaestus.core.ControlledClock;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceQueryService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
class AgentRunTiming {

    record Reading(@Nullable Instant replayNow) {}

    private final Clock clock;
    private final WorkspaceQueryService workspaces;

    AgentRunTiming(Clock clock, WorkspaceQueryService workspaces) {
        this.clock = clock;
        this.workspaces = workspaces;
    }

    @Nullable
    Instant replayNow() {
        return ControlledClock.replayInstant(clock);
    }

    Reading read() {
        return new Reading(replayNow());
    }

    List<Long> workspaceIds() {
        return workspaces.findIds();
    }

    static @Nullable UUID conversationId(String subject) {
        if (!subject.startsWith("conversation:")) return null;
        try {
            return UUID.fromString(subject.substring("conversation:".length()));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
