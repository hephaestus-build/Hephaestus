package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * The searches over checks. Staff lists and counts admit operational findings only.
 * Personal histories exclude board reviews.
 */
public interface CheckQueries {
    Page<ReviewCheck> list(
            long workspaceId, CheckQueryFilter filter, CheckSort sort, boolean displayableOnly, Pageable page);

    long countMatching(long workspaceId, CheckQueryFilter filter, boolean displayableOnly);

    long countProblems(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child);

    /** The problems that the matching checks saw: one row for each problem in each check. */
    Page<Finding> problems(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child, Pageable page);

    /**
     * The developers' checks recorded from {@code since}, newest first.
     */
    List<CheckFacts> forDevelopersSince(
            long workspaceId, Collection<Long> developers, Instant since, boolean currentOnly);

    /** The developers with a check recorded from {@code since}, whatever its outcome or currentness. */
    List<Long> developersSince(long workspaceId, Instant since);

    List<ReviewCheck> ordered(long workspaceId, List<UUID> ids);

    /**
     * Each of {@code reviewIds}' place among the developer's reviews of its work: the reviews of the
     * same work that recorded a check about the developer, oldest first, whatever a list's filters
     * keep. By review id.
     */
    Map<UUID, PlaceOnWork> placesOnWork(long workspaceId, long developerId, Collection<UUID> reviewIds);

    /** A review's place among its work's reviews, from 1, and how many there are. */
    record PlaceOnWork(int position, int total) {}
}
