package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemState;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Where one problem stands now, from its findings.
 *
 * @param checkId the check whose finding decides the state
 */
@NamedInterface(name = "check", propagate = false)
public record Standing(UUID problemId, ProblemState state, UUID checkId) {}
