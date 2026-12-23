package de.tum.cit.aet.hephaestus.connections.provider.calls;

import java.time.Duration;

/** The repeats of the application without their waits. */
public final class ProviderReadsFixture {
    private ProviderReadsFixture() {}

    public static ProviderReads withoutWaits() {
        return new ProviderReads(Duration.ofMillis(1));
    }
}
