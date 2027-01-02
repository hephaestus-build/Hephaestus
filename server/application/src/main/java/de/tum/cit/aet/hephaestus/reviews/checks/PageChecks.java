package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.modulith.NamedInterface;

/**
 * The checks that a practice page reads. It decides neither the audience nor the use of their sources: the caller asks
 * {@link CheckVisibilityPolicy} before it uses any.
 */
@NamedInterface(name = "check", propagate = false)
public interface PageChecks {
    /**
     * The later checks of these developers on these practices that can close feedback, recorded after {@code from} and
     * before {@code to}, both strictly, oldest first. {@link CheckRepository#findLaterOpportunities} gives the rules.
     */
    List<CheckFacts> later(
            long workspaceId, Collection<Long> developerIds, Collection<Long> practiceIds, Instant from, Instant to);
}
