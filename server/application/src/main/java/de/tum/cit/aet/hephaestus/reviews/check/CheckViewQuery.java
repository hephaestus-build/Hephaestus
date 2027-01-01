package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "check", propagate = false)
public class CheckViewQuery {

    private final ReviewPracticeQueries practices;
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository reviewPractices;
    private final ProductReferenceQuery references;
    private final CheckRepository checks;
    private final CheckFreshness freshness;

    public Optional<CheckView> latestForDeveloper(long workspaceId, long developerId) {
        return checks.findLatestShownOfDeveloper(workspaceId, developerId)
                .map(check -> views(workspaceId, List.of(check.facts()), true).getFirst());
    }

    /** Views with the feedback mode that each check was sealed in, for every developer read. */
    public List<CheckView> views(long workspaceId, Collection<CheckFacts> checks) {
        return prefetched(views(workspaceId, checks, true));
    }

    /**
     * Views whose freshness is read on first use, for a read that asks about few of them or none: a standing asks only
     * about the checks it quotes. A look-back of many checks then does not read the work behind each one.
     */
    public List<CheckView> viewsOnDemand(long workspaceId, Collection<CheckFacts> checks) {
        return views(workspaceId, checks, true);
    }

    /**
     * Views for an operator's read of review checks and their problems. It shows every check and
     * never asks whether one counts, so it skips the feedback-mode read: each view's mode is null.
     */
    public List<CheckView> operatorViews(long workspaceId, Collection<CheckFacts> checks) {
        return prefetched(views(workspaceId, checks, false));
    }

    // A read that shows each view's freshness reads it for all of them at once, not once per view.
    private static List<CheckView> prefetched(List<CheckView> views) {
        SourceFreshness.prefetch(views);
        return views;
    }

    private List<CheckView> views(long workspaceId, Collection<CheckFacts> checks, boolean sealedFeedbackModes) {
        if (checks.isEmpty()) {
            return List.of();
        }
        if (checks.stream().anyMatch(check -> check.workspaceId() != workspaceId)) {
            throw new IllegalArgumentException("Checks do not belong to the workspace");
        }
        var practiceById = practices.inUseById(
                workspaceId, checks.stream().map(CheckFacts::practiceId).collect(Collectors.toSet()));
        // A practice arrives with its current version; only a check pinned to an older one needs a read.
        Map<Long, PracticeVersionFacts> versionById = new HashMap<>();
        practiceById.values().forEach(practice -> {
            var current = practice.current();
            versionById.put(current.id(), current);
        });
        Set<Long> pinnedElsewhere = checks.stream()
                .map(CheckFacts::practiceVersionId)
                .filter(Objects::nonNull)
                .filter(id -> !versionById.containsKey(id))
                .collect(Collectors.toSet());
        if (!pinnedElsewhere.isEmpty()) versionById.putAll(practices.versions(workspaceId, pinnedElsewhere));
        var reviewById = reviews
                .findByWorkspaceIdAndIdIn(
                        workspaceId,
                        checks.stream().map(CheckFacts::reviewId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(Review::getId, Function.identity()));
        var itemById = references.referenced(
                workspaceId,
                checks.stream().map(CheckFacts::itemId).distinct().toList());
        var activeItems = itemById.entrySet().stream()
                .filter(entry -> entry.getValue().active())
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().ref()));
        var sourceStates = new SourceFreshness(rows -> freshness.freshness(workspaceId, rows, activeItems));
        var sealedModes = new HashMap<ReviewPractice.Id, FeedbackMode>();
        if (sealedFeedbackModes)
            reviewPractices
                    .findSealedFeedbackModes(workspaceId, reviewById.keySet())
                    .forEach(recorded -> sealedModes.put(
                            new ReviewPractice.Id(recorded.reviewId(), recorded.practiceId()), recorded.mode()));
        return checks.stream()
                .map(check -> new CheckView(
                        check,
                        Objects.requireNonNull(practiceById.get(check.practiceId())),
                        check.practiceVersionId() == null ? null : versionById.get(check.practiceVersionId()),
                        Objects.requireNonNull(reviewById.get(check.reviewId())),
                        Objects.requireNonNull(itemById.get(check.itemId())).reference(),
                        sourceStates,
                        sealedModes.get(new ReviewPractice.Id(check.reviewId(), check.practiceId()))))
                .toList();
    }
}
