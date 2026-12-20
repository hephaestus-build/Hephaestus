package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.modulith.NamedInterface;

/**
 * The results that a practice page reads. It decides neither the audience nor the use of their sources: the caller asks
 * {@link ResultVisibilityPolicy} before it uses any.
 */
@NamedInterface(name = "result", propagate = false)
public interface PageResults {
    /**
     * The later results of these developers on these practices that can close feedback, recorded after {@code from} and
     * before {@code to}, both strictly, oldest first. {@link ResultRepository#findLaterOpportunities} gives the rules.
     */
    List<ResultFacts> later(
            long workspaceId, Collection<Long> developerIds, Collection<Long> practiceIds, Instant from, Instant to);
}
