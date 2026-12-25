package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class PublicReviewEligibility {
    private final ReviewSnapshotQuery reviews;
    private final ItemDescriptorRegistry catalog;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final AnsweredProblems answeredProblems;

    public Set<UUID> publicResultIds(ReviewJob job, List<AdmittedResultSnapshot> results) {
        return publishable(job, results).stream()
                .filter(result -> result.candidate().developerId() != null)
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toSet());
    }

    /** The results that would be public if they named a linked author. Each names none, so it stays private. */
    public Set<UUID> unlinkedAuthorResultIds(ReviewJob job, List<AdmittedResultSnapshot> results) {
        return publishable(job, results).stream()
                .filter(result -> result.candidate().developerId() == null)
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toSet());
    }

    /**
     * The results of a linked author that only their practice's feedback places keep off the work: the practice is Off
     * or On request, an admin stopped it after the review was asked for, or the workspace turned work copies off.
     */
    public Set<UUID> placeWithheldResultIds(ReviewJob job, List<AdmittedResultSnapshot> results) {
        return authorResults(job, results, false).stream()
                .filter(result -> result.candidate().developerId() != null)
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toSet());
    }

    /** The results that every rule but the linked author lets reach the work. */
    private List<AdmittedResultSnapshot> publishable(ReviewJob job, List<AdmittedResultSnapshot> results) {
        return authorResults(job, results, true);
    }

    /**
     * The results about the reviewed item's author, at the pinned practice version, on an item that takes a copy on the
     * work, whose feedback places let them reach the work unasked, or, with {@code onWork} false, do not.
     */
    private List<AdmittedResultSnapshot> authorResults(
            ReviewJob job, List<AdmittedResultSnapshot> results, boolean onWork) {
        var review = reviews.find(job.getWorkspaceId(), job.getReviewId());
        if (review.isEmpty() || review.get().kind() != ReviewKind.ITEM) return List.of();
        var snapshot = review.get();
        var descriptor = catalog.descriptorFor(snapshot.item().kind());
        if (descriptor.isEmpty()
                || descriptor.get().copyCapabilities().stream()
                        .noneMatch(capability ->
                                capability == CopyCapability.SUMMARY || capability == CopyCapability.LINE_NOTE))
            return List.of();
        // An Off, On request, stopped or work-copy-off practice's result stays recorded; it only cannot reach the work.
        var places = feedbackModes.effectivePlaces(
                job.getWorkspaceId(),
                results.stream().map(result -> result.candidate().practiceId()).toList());
        var stopped = stoppedPractices.ofReview(job.getWorkspaceId(), job.getReviewId());
        return results.stream()
                .filter(result -> result.candidate().itemId() == snapshot.item().itemId()
                        && snapshot.practices().stream()
                                .anyMatch(practice -> practice.practiceId()
                                                == result.candidate().practiceId()
                                        && practice.practiceVersionId()
                                                == result.candidate().practiceVersionId()
                                        && practice.definition().about() == AboutRole.AUTHOR)
                        && (!stopped.contains(result.candidate().practiceId())
                                        && places.getOrDefault(
                                                        result.candidate().practiceId(),
                                                        FeedbackPlaces.of(FeedbackMode.OFF))
                                                .allowsUnasked(FeedbackDestination.ON_WORK))
                                == onWork)
                .toList();
    }

    /** After destination policy, the plan uses this same per-problem exclusion on the work and in private. */
    public Set<UUID> answeredProblems(ReviewJob job, List<AdmittedResultSnapshot> results, Instant asOf) {
        return answeredProblems(job.getWorkspaceId(), job.getReviewId(), results, asOf);
    }

    /** {@link #answeredProblems(ReviewJob, List, Instant)} of the review {@code reviewId}. */
    public Set<UUID> answeredProblems(
            long workspaceId, UUID reviewId, List<AdmittedResultSnapshot> results, Instant asOf) {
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
        candidates.forEach((developer, ids) ->
                excluded.addAll(answeredProblems.answered(workspaceId, developer, ids, asOf, reviewId)));
        return Set.copyOf(excluded);
    }
}
