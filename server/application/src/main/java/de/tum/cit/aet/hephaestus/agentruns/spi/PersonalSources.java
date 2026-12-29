package de.tum.cit.aet.hephaestus.agentruns.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The sources of a person's jobs and calls, read again in the transaction of a live erasure step. */
public interface PersonalSources {
    Found of(PersonScope person);

    record Found(Set<UUID> reviews, Set<CallSource> calls) {}

    /** A turn in its workspace or a report draft without one, even before its first call. */
    record CallSource(UUID source, @Nullable Long workspaceId) {}

    // Each owner is a required dependency. A collection could silently omit one of them.
    interface Reviews extends PersonalSources {}

    interface Mentor extends PersonalSources {}

    interface Instance extends PersonalSources {}
}
