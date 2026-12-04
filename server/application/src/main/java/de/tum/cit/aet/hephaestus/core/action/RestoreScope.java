package de.tum.cit.aet.hephaestus.core.action;

import java.time.Instant;

/** What admission compares with the latest restore to decide whether a checked kind needs a readback. */
public sealed interface RestoreScope {
    /** The time of the source that asks for this effect. */
    record SourceTime(Instant instant) implements RestoreScope {}

    /** The provider work item, identified within its workspace. */
    record Target(String providerTarget) implements RestoreScope {}
}
