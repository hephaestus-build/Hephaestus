package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.AboutRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewSnapshotQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PublicReviewEligibility {
    private final ReviewSnapshotQuery reviews;
    private final ItemDescriptorRegistry catalog;
    private final FeedbackModeQuery feedbackModes;
    private final AnsweredProblems answeredProblems;

    public Set<UUID> publicResultIds(ReviewJob job, List<AdmittedResultSnapshot> results) {
        var review = reviews.find(job.getWorkspaceId(), job.getReviewId());
        if (review.isEmpty() || review.get().kind() != ReviewKind.ITEM) return Set.of();
        var snapshot = review.get();
        var descriptor = catalog.descriptorFor(snapshot.item().kind());
        if (descriptor.isEmpty()
                || descriptor.get().copyCapabilities().stream()
                        .noneMatch(capability ->
                                capability == CopyCapability.SUMMARY || capability == CopyCapability.LINE_NOTE))
            return Set.of();
        // An Off or On request practice's result stays recorded; it only cannot support feedback on the work.
        var modes = feedbackModes.effectiveModes(
                job.getWorkspaceId(),
                results.stream().map(result -> result.candidate().practiceId()).toList());
        return results.stream()
                .filter(result -> result.candidate().developerId() != null
                        && result.candidate().itemId() == snapshot.item().itemId()
                        && snapshot.practices().stream()
                                .anyMatch(practice -> practice.practiceId()
                                                == result.candidate().practiceId()
                                        && practice.practiceVersionId()
                                                == result.candidate().practiceVersionId()
                                        && practice.definition().about() == AboutRole.AUTHOR)
                        && FeedbackPlaces.of(
                                        modes.getOrDefault(result.candidate().practiceId(), FeedbackMode.OFF))
                                .allowsUnasked(FeedbackDestination.ON_WORK))
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toSet());
    }

    /** After destination policy, the plan uses this same per-problem exclusion on the work and in private. */
    Set<UUID> answeredProblems(ReviewJob job, List<AdmittedResultSnapshot> results, Instant asOf) {
        var candidates = new HashMap<Long, List<UUID>>();
        for (var result : results) {
            Long developer = result.candidate().developerId();
            if (developer == null || result.candidate().outcome() != ResultOutcome.NOT_MET) continue;
            result.problems().stream()
                    .map(AdmittedProblemSnapshot::id)
                    .forEach(id -> candidates
                            .computeIfAbsent(developer, ignored -> new ArrayList<>())
                            .add(id));
        }
        var excluded = new HashSet<UUID>();
        candidates.forEach((developer, ids) -> excluded.addAll(
                answeredProblems.answered(job.getWorkspaceId(), developer, ids, asOf, job.getReviewId())));
        return Set.copyOf(excluded);
    }
}
