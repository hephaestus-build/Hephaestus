package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.people.People.AccountView;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Where;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Finding;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Findings;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted.Admitted;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted.ProblemNews;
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
    private static final String AUTHOR = "AUTHOR";

    private final ItemPlans plans;
    private final AdmittedFindings findings;
    private final ReviewSnapshotQuery reviews;
    private final FeedbackModeQuery modes;
    private final de.tum.cit.aet.hephaestus.accounts.people.People accounts;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(ResultsAdmitted event) {
        for (Admitted result : event.results()) {
            // A result that no longer holds says nothing about the item as it is.
            if (result.lapsed() == null) {
                plan(event, result);
            }
        }
    }

    private void plan(ResultsAdmitted event, Admitted result) {
        long workspaceId = event.workspaceId();
        long itemId = event.itemId();
        Findings stored = findings.of(workspaceId, result.resultId());
        FeedbackPlaces places = places(event, result, stored.automatic());
        String person = person(result);
        boolean onWork = AUTHOR.equals(result.aboutRole()) && places.allowsOnWork();
        // Only a person who can sign in has a Mentor, so what may not stand on the work reaches nobody else.
        boolean told = person != null
                && places.allowsUnasked(FeedbackDestination.CONVERSATION)
                && (onWork || People.account(person) != null);

        Map<UUID, Finding> seen =
                stored.problems().stream().collect(Collectors.toMap(Finding::problemId, Function.identity()));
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
                        Finding finding = seen.get(id);
                        found.add(ItemPlans.Result.found(
                                id,
                                person,
                                !onWork,
                                serious(problem.severity()),
                                finding == null ? null : finding.statement(),
                                places(finding)));
                    }
                }
            }
        }
        // A practice that is met, or a problem that nobody is told, still says what the review found out.
        if (!found.isEmpty() || !earlierWork(event)) {
            plans.reviewCompleted(
                    workspaceId,
                    itemId,
                    "results:" + result.resultId(),
                    Objects.requireNonNullElse(stored.revision(), ""),
                    found);
        }
    }

    /**
     * Where feedback of this result may appear. The mode is the one that the review recorded with its first result. A
     * practice that stopped meanwhile, or whose comments on the work were turned off, has fewer places now. A review of
     * earlier work tells nobody.
     */
    private FeedbackPlaces places(ResultsAdmitted event, Admitted result, boolean automatic) {
        FeedbackPlaces none = FeedbackPlaces.of(FeedbackMode.OFF);
        return earlierWork(event) || !automatic
                ? none
                : modes.effectivePlaces(event.workspaceId(), List.of(result.practiceId()))
                        .getOrDefault(result.practiceId(), none);
    }

    private boolean earlierWork(ResultsAdmitted event) {
        return reviews.kindAndOrigin(event.workspaceId(), event.reviewId())
                .filter(review -> review.origin() != ReviewOrigin.BACKFILL)
                .isEmpty();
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

    private static List<Where> places(@Nullable Finding finding) {
        return finding == null
                ? List.of()
                : finding.lines().stream()
                        .filter(lines -> PinnedInlineAnchors.isChange(lines.source()))
                        .map(lines -> new Where(lines.path(), lines.from(), lines.to()))
                        .toList();
    }

    private static boolean serious(@Nullable String severity) {
        return Severity.CRITICAL.name().equals(severity)
                || Severity.MAJOR.name().equals(severity);
    }
}
