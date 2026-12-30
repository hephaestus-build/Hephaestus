package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.people.People.AccountView;
import de.tum.cit.aet.hephaestus.mentor.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentor.together.People;
import de.tum.cit.aet.hephaestus.mentor.together.Where;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted.Admitted;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted.ProblemNews;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts what a review found into the plan of its item, in the transaction that stores the result. So a result and its
 * plan exist together or not at all. The admission holds the item's lock, and the lock of the item's number comes after
 * it.
 *
 * <p>A problem that is gone closes its entries whatever the settings say. A new problem is planned only if feedback of
 * its practice may appear without a question of the person.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AdmittedResults {
    private static final String DIFF = "scm.pull-request.diff";
    private static final String NEW_SIDE = "NEW";
    private static final String AUTHOR = "AUTHOR";

    private final ItemPlans plans;
    private final ResultRepository results;
    private final SightingRepository sightings;
    private final EvidenceRepository evidence;
    private final ReviewSnapshotQuery reviews;
    private final ReviewPracticeRepository practices;
    private final FeedbackModeQuery modes;
    private final de.tum.cit.aet.hephaestus.accounts.people.People accounts;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(ResultsAdmitted event) {
        for (Admitted result : event.results()) {
            if (!result.problems().isEmpty() && !replaced(event.workspaceId(), result.resultId())) {
                plan(event, result);
            }
        }
    }

    /** An older review that ends late says nothing about the item as it is. */
    private boolean replaced(long workspaceId, UUID resultId) {
        return !results.findReplacedIds(workspaceId, new UUID[] {resultId}).isEmpty();
    }

    private void plan(ResultsAdmitted event, Admitted result) {
        long workspaceId = event.workspaceId();
        long itemId = event.itemId();
        FeedbackPlaces places = places(event, result);
        String person = person(result);
        boolean onWork = AUTHOR.equals(result.aboutRole()) && places.allowsOnWork();
        // Only a person who can sign in has a Mentor, so what may not stand on the work reaches nobody else.
        boolean told = person != null
                && places.allowsUnasked(FeedbackDestination.CONVERSATION)
                && (onWork || People.account(person) != null);

        Map<UUID, Sighting> seen = sightings.findSeen(workspaceId, List.of(result.resultId())).stream()
                .collect(Collectors.toMap(Sighting::getProblemId, Function.identity()));
        Map<UUID, List<Where>> quotes = quotes(workspaceId, itemId, result.resultId());
        List<ItemPlans.Result> found = new ArrayList<>();
        for (ProblemNews problem : result.problems()) {
            UUID id = problem.problemId();
            switch (problem.news()) {
                case WITHDRAWN ->
                    plans.resultChanged(
                            workspaceId,
                            itemId,
                            "withdrawn:" + result.resultId() + ":" + id,
                            id,
                            ItemPlans.Look.WITHDRAWN);
                case REPAIRED -> found.add(ItemPlans.Result.gone(id));
                case FIRST, AGAIN -> {
                    if (told && person != null) {
                        Sighting sighting = seen.get(id);
                        found.add(ItemPlans.Result.found(
                                id,
                                person,
                                !onWork,
                                serious(problem.severity()),
                                sighting == null ? null : sighting.getStatement(),
                                quotes.getOrDefault(id, List.of())));
                    }
                }
            }
        }
        if (!found.isEmpty()) {
            plans.reviewCompleted(
                    workspaceId, itemId, "results:" + result.resultId(), revision(workspaceId, result), found);
        }
    }

    /**
     * Where feedback of this result may appear. The mode is the one that the review recorded with its first result. A
     * practice that stopped meanwhile, or whose comments on the work were turned off, has fewer places now. A review of
     * earlier work tells nobody.
     */
    private FeedbackPlaces places(ResultsAdmitted event, Admitted result) {
        FeedbackPlaces none = FeedbackPlaces.of(FeedbackMode.OFF);
        boolean earlierWork = reviews.kindAndOrigin(event.workspaceId(), event.reviewId())
                .filter(review -> review.origin() != ReviewOrigin.BACKFILL)
                .isEmpty();
        boolean automatic = practices.findSealedFeedbackModes(event.workspaceId(), List.of(event.reviewId())).stream()
                .anyMatch(one -> one.practiceId() == result.practiceId() && one.mode() == FeedbackMode.AUTOMATIC);
        return earlierWork || !automatic
                ? none
                : modes.effectivePlaces(event.workspaceId(), List.of(result.practiceId()))
                        .getOrDefault(result.practiceId(), none);
    }

    /** Whom the result is about. Null for a result about the work, and for a person whose account is being erased. */
    private @Nullable String person(Admitted result) {
        Long account = result.aboutAccountId();
        AccountView view = account == null ? null : accounts.find(account).orElse(null);
        if (view == null || view.erased()) {
            return null;
        }
        // Somebody who never signed in, or may not, has no Mentor.
        return view.active() ? People.person(view.id()) : People.toolAccount(view.id());
    }

    /** The places of the quotes from the changed files of this item, for each problem. A line of the old side is not in the file. */
    private Map<UUID, List<Where>> quotes(long workspaceId, long itemId, UUID resultId) {
        return evidence
                .findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspaceId, List.of(resultId))
                .stream()
                .filter(quote -> quote.getProblemId() != null
                        && quote.getPath() != null
                        && quote.getFrom() != null
                        && Objects.equals(quote.getItemId(), itemId)
                        && DIFF.equals(quote.getSource())
                        && NEW_SIDE.equals(quote.getSide()))
                .collect(Collectors.groupingBy(
                        Evidence::getProblemId,
                        Collectors.mapping(
                                quote -> new Where(quote.getPath(), quote.getFrom(), quote.getTo()),
                                Collectors.toList())));
    }

    private String revision(long workspaceId, Admitted result) {
        String revision = results.findByIdAndWorkspaceId(result.resultId(), workspaceId)
                .orElseThrow()
                .getRevision();
        return revision == null ? "" : revision;
    }

    private static boolean serious(@Nullable String severity) {
        return Severity.CRITICAL.name().equals(severity)
                || Severity.MAJOR.name().equals(severity);
    }
}
