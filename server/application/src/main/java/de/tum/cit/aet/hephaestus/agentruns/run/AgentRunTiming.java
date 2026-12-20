package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import java.time.Clock;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
class AgentRunTiming {

    record Reading(@Nullable Instant replayNow) {}

    private final Clock clock;

    AgentRunTiming(Clock clock) {
        this.clock = clock;
    }

    @Nullable
    Instant replayNow() {
        return ControlledClock.replayInstant(clock);
    }

    Reading read() {
        return new Reading(replayNow());
    }
}
