package de.tum.cit.aet.hephaestus.context.commands.action;

import java.time.Instant;
import java.util.Objects;

/** What admission compares with the latest restore to decide whether a checked kind needs a readback. */
public sealed interface RestoreScope {
    /** The time of the source that asks for this effect. */
    record SourceTime(Instant instant) implements RestoreScope {
        public SourceTime {
            Objects.requireNonNull(instant);
        }
    }

    /** The provider work item, identified within its workspace. */
    record Target(String providerTarget, Instant targetCreatedAt) implements RestoreScope {
        public Target {
            Objects.requireNonNull(providerTarget);
            Objects.requireNonNull(targetCreatedAt);
        }
    }

    /** A new action of this kind needs no restore check. */
    enum NotNeeded implements RestoreScope {
        INSTANCE
    }
}
