package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.spi.ProblemState;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Where one problem stands now, from its sightings.
 *
 * @param resultId the result whose sighting decides the state
 */
@NamedInterface(name = "result", propagate = false)
public record Standing(UUID problemId, ProblemState state, UUID resultId) {}
