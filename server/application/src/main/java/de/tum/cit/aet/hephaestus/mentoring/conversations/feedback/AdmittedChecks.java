package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People.AccountView;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Where;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksAdmitted;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksAdmitted.Admitted;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksAdmitted.ProblemNews;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Findings;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshotQuery;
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
 * Puts what a review found into the plan of its item, in the transaction that stores the check. So a check and its
 * plan exist together or not at all. The admission holds the item's lock, and the lock of the item's number comes after
 * it.
 *
 * <p>A problem that is gone closes its entries whatever the settings say. A new problem is planned only if feedback of
 * its practice may appear without a question of the person.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AdmittedChecks {
    private static final String AUTHOR = "AUTHOR";

    private final ItemPlans plans;
    private final AdmittedFindings findings;
    private final ReviewSnapshotQuery reviews;
    private final FeedbackModeQuery modes;
    private final de.tum.cit.aet.hephaestus.accounts.identities.people.People accounts;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(ChecksAdmitted event) {
        for (Admitted check : event.checks()) {
            // A check that no longer holds says nothing about the item as it is.
            if (check.lapsed() == null) {
                plan(event, check);
            }
        }
    }

    private void plan(ChecksAdmitted event, Admitted check) {
        long workspaceId = event.workspaceId();
        long itemId = event.itemId();
        Findings stored = findings.of(workspaceId, check.checkId());
        FeedbackPlaces places = places(event, check, stored.automatic());
        String person = person(check);
        boolean onWork = AUTHOR.equals(check.aboutRole()) && places.allowsOnWork();
        // Only a person who can sign in has a personal session, so what may not stand on the work reaches nobody else.
        boolean told = person != null
                && places.allowsUnasked(FeedbackDestination.CONVERSATION)
                && (onWork || People.account(person) != null);

        Map<UUID, Finding> seen =
                stored.problems().stream().collect(Collectors.toMap(Finding::problemId, Function.identity()));
        List<ItemPlans.ProblemUpdate> found = new ArrayList<>();
        for (ProblemNews problem : check.problems()) {
            UUID id = problem.problemId();
            switch (problem.news()) {
                case WITHDRAWN ->
                    plans.checkChanged(
                            workspaceId,
                            itemId,
                            "withdrawn:" + check.checkId() + ":" + id,
                            id,
                            ItemPlans.Look.WITHDRAWN);
                case REPAIRED -> found.add(ItemPlans.ProblemUpdate.gone(id));
                case FIRST, AGAIN -> {
                    if (told && person != null) {
                        Finding finding = seen.get(id);
                        found.add(ItemPlans.ProblemUpdate.found(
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
                    "checks:" + check.checkId(),
                    Objects.requireNonNullElse(stored.revision(), ""),
                    found);
        }
    }

    /**
     * Where feedback of this check may appear. The mode is the one that the review recorded with its first check. A
     * practice that stopped meanwhile, or whose comments on the work were turned off, has fewer places now. A review of
     * earlier work tells nobody.
     */
    private FeedbackPlaces places(ChecksAdmitted event, Admitted check, boolean automatic) {
        FeedbackPlaces none = FeedbackPlaces.of(FeedbackMode.OFF);
        return earlierWork(event) || !automatic
                ? none
                : modes.effectivePlaces(event.workspaceId(), List.of(check.practiceId()))
                        .getOrDefault(check.practiceId(), none);
    }

    private boolean earlierWork(ChecksAdmitted event) {
        return reviews.kindAndOrigin(event.workspaceId(), event.reviewId())
                .filter(review -> review.origin() != ReviewOrigin.BACKFILL)
                .isEmpty();
    }

    /** Whom the check is about. Null for a check about the work, and for a person whose account is being erased. */
    private @Nullable String person(Admitted check) {
        Long account = check.aboutAccountId();
        AccountView view = account == null ? null : accounts.find(account).orElse(null);
        if (view == null || view.erased()) {
            return null;
        }
        // Somebody who never signed in, or may not, has no personal session.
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
