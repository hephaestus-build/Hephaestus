package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * What a person wrote in this workspace ends. It is published when the erasure of the person is admitted, also when the
 * erasure then waits or stops, and again after the last source is erased. A reader that kept such words outside the
 * database has to end them.
 *
 * <p>A person can have a lot of work, so several of these events name it. Each can be repeated alone.
 *
 * @param since when the first of this work was there, so no earlier word can repeat it
 * @param looked the {@link Looked names} of at most {@link #PAGE} of the places that hold this work
 */
public record PersonWorkErased(
        UUID id,
        long workspaceId,
        Instant since,
        @ContentFree Set<String> looked) {
    public static final int PAGE = 1_000;

    public PersonWorkErased {
        looked = Set.copyOf(looked);
        if (looked.isEmpty() || looked.size() > PAGE) throw new IllegalArgumentException("Not a page of work");
    }
}
