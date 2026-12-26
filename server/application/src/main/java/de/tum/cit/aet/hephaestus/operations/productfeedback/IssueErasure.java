package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.IssueActions;
import de.tum.cit.aet.hephaestus.delivery.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the actions of erased reports into removals of their GitHub issues ({@link IssueRemoval}). It reads nothing from
 * GitHub, and it leaves no person data in an action: a removal knows where the issue is, its marker and the report's id.
 *
 * <p>Call it in the transaction that deletes the reports. It locks the filings, then the actions, each in the order of
 * their ids. Everything that adds an action of a report holds the lock of its filing, so no action follows.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IssueErasure {
    private static final Logger log = LoggerFactory.getLogger(IssueErasure.class);

    private final ProductFeedbackFilingRepository filings;
    private final IssueActions actions;
    private final ReportIssues issues;
    private final DestinationSettings destinations;
    private final Clock clock;

    /**
     * Removes the issues of an account's reports. It finds the actions by the account and by the reports, so it does not
     * depend on what another part of the erasure already did.
     */
    public void ofAccount(long accountId) {
        erase(filings.lockAllByAccount(accountId), accountId);
    }

    public void ofWorkspace(long workspaceId) {
        erase(filings.lockAllByWorkspace(workspaceId), null);
    }

    private void erase(List<ProductFeedbackFiling> filed, @Nullable Long accountId) {
        Map<UUID, ProductFeedbackFiling> erased =
                filed.stream().collect(Collectors.toMap(ProductFeedbackFiling::getFeedbackId, Function.identity()));
        var locked = actions.lock(erased.keySet(), accountId);
        // One more look for an action that was committed while the first read waited for a row.
        for (var again = actions.lock(erased.keySet(), accountId);
                !ids(again).equals(ids(locked));
                again = actions.lock(erased.keySet(), accountId)) locked = again;
        actions.forget(locked.stream()
                .filter(action -> action.wanted() != Wanted.GONE && !action.mayExist())
                .map(IssueAction::id)
                .toList());
        locked.stream()
                .filter(action -> action.mayExist() || action.wanted() == Wanted.GONE)
                .collect(Collectors.groupingBy(IssueAction::report))
                .forEach((report, issuesOfReport) -> remove(report, erased.get(report), issuesOfReport));
    }

    private static List<UUID> ids(List<IssueAction> actions) {
        return actions.stream().map(IssueAction::id).toList();
    }

    private void remove(UUID report, @Nullable ProductFeedbackFiling filing, List<IssueAction> known) {
        for (IssueAction action : known) {
            if (action.wanted() == Wanted.GONE) continue;
            var place = issues.place(action.place());
            if (place == null) place = beforeItsFirstWrite(report, filing, action);
            if (place == null) {
                actions.forget(List.of(action.id()));
                log.warn("An erased report has an issue action without a repository: actionId={}", action.id());
                continue;
            }
            issues.remove(action, place);
        }
        for (IssueAction action : known) {
            var place = issues.place(action.place());
            if (place == null) continue;
            issues.addSuccessors(report, place);
            // The marker of a private issue from before 1.0 is not known: the issue can be the first one, or a later
            // one that the reporter made private. The first one carries the report's id, and the others follow it.
            if (!place.publicIssue()
                    && place.repositoryId() != null
                    && known.stream().noneMatch(each -> each.key().equals(ReportIssues.key(report))))
                issues.search(report, report, IssuePlace.in(place.home(), place.since()));
        }
    }

    /**
     * Where a restored action can have written after its backup. The backup holds no place, because the action had
     * written nothing yet. Null when nothing names a repository.
     */
    private @Nullable IssuePlace beforeItsFirstWrite(
            UUID report, @Nullable ProductFeedbackFiling filing, IssueAction action) {
        Instant first = filing == null || filing.getFirstAttemptAt() == null
                ? clock.instant().minus(Duration.ofHours(1))
                : filing.getFirstAttemptAt();
        if (!ReportIssues.marker(action.key()).equals(report)) {
            String publicRepository = destinations.current().getPublicRepository();
            return publicRepository == null ? null : IssuePlace.named(publicRepository, true, first);
        }
        if (filing == null || filing.getRepository() == null) return null;
        return new IssuePlace(
                filing.getRepository(),
                filing.getRepositoryId(),
                filing.getRepositoryNodeId(),
                filing.getInstallationId(),
                null,
                null,
                filing.publicRoute(),
                first);
    }
}
