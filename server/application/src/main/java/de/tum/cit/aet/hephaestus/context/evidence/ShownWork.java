package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** The work of a person that a session can have looked at. An erasure asks before it deletes the rows that say so. */
public interface ShownWork {
    /**
     * @param since when the first of this work was there
     * @param looked the {@link Looked names} of the places that hold it, never empty
     */
    record Shown(Instant since, Set<String> looked) {
        public Shown {
            looked = Set.copyOf(looked);
        }
    }

    /** A tool whose people Hephaestus stores itself. It names the items that show words or work of the person. */
    interface Source {
        /** The items, each with the earliest time at which a session could look at that work. */
        Map<Long, Instant> of(long workspaceId, PersonScope person);
    }

    /** By workspace. A workspace without work of the person is absent. */
    Map<Long, Shown> of(PersonScope person);
}
