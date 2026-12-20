package de.tum.cit.aet.hephaestus.reviews.practices.profile;

import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProfileChangeResolvedBy;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The developer's Practice page feedback that the profile reads. The mentor owns feedback, how it closes and which of it
 * the developer reads, so it answers.
 */
@NamedInterface(name = "profile", propagate = false)
public interface ProfileFeedbackFacts {
    /** The developer's readable, not withdrawn Practice page feedback of the look-back before {@code now}. */
    Facts find(long ws, long account, Instant now, OverviewWindow window);

    /** Each developer's open Practice page feedback now, as the developer's own page counts it. */
    Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds);

    /**
     * @param recent the feedback, in the order the mentor read it
     * @param reviewedAtByRun when each review whose feedback was created inside the window created it
     * @param evidenceByFeedback the results that each feedback card shows
     * @param resolutionByFeedback what the work says about each feedback at the window's end
     * @param resolutionBeforeByFeedback what the work says about each feedback at the window's start
     * @param addressed the feedback that the developer marked addressed or not applicable by the window's end
     * @param closures how each closed feedback closed by the window's end; open feedback has no entry
     */
    @NamedInterface(name = "profile", propagate = false)
    record Facts(
            List<RecentFeedback> recent,
            Map<UUID, Instant> reviewedAtByRun,
            Map<UUID, List<ResultView>> evidenceByFeedback,
            Map<UUID, WorkResolution> resolutionByFeedback,
            Map<UUID, WorkResolution> resolutionBeforeByFeedback,
            Set<UUID> addressed,
            Map<UUID, Closure> closures) {}

    /** One piece of feedback: what the profile reads of it. */
    @NamedInterface(name = "profile", propagate = false)
    record RecentFeedback(UUID id, UUID reviewId) {}

    /**
     * The earliest way the feedback closed. {@code resolvedBy} is null when a change to the practice's review criteria
     * closed it, which the profile reports as no change.
     */
    @NamedInterface(name = "profile", propagate = false)
    record Closure(Instant at, @Nullable ProfileChangeResolvedBy resolvedBy) {}
}
