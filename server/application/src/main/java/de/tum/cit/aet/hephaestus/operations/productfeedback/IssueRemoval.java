package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackCleanupNeedsActionEvent;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackCleanupActionDTO;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scrubs the issues of erased reports. A public issue first moves to the private repository when one can take it. Then
 * its title and body are replaced and it is closed. The app cannot delete an issue or its edit history. So each scrubbed
 * issue, and each removal that has not finished after {@link ReportIssues#REMOVED_WITHIN}, becomes a step for the
 * instance admins: they get an email, Needs action shows where the issue is, and the action stays until an admin confirms
 * the step.
 *
 * <p>The action keeps each place that the removal learns, before it removes the marker that finds the issue. So a later
 * attempt goes on by the issue's number.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
@RequiredArgsConstructor
class IssueRemoval {
    private static final Logger log = LoggerFactory.getLogger(IssueRemoval.class);

    static final String ERASED = "Erased at the reporter's request";
    static final String MARKER_REMOVED = "MARKER_REMOVED";
    private static final int LIMIT = 100;

    private final IssueRemovals removals;
    private final ReportIssues reports;
    private final DestinationSettings destinations;
    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final ProductFeedbackMeters meters;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;

    /** One issue of an erased report, as an attempt or a restore check asks GitHub for it. */
    private record Search(UUID report, UUID actionId, UUID marker) {}

    /** One attempt to scrub the issue of the action. */
    ActionResult remove(ActionAttempt attempt, UUID report) {
        boolean fenced = false;
        try {
            var search = new Search(report, attempt.id(), IssueActionKeys.marker(attempt.idempotencyKey()));
            var place = Objects.requireNonNull(reports.place(attempt.readbackRef()), "A removal has a place");
            if (place.repositoryId() == null || place.installationId() == null) {
                var reached = reach(place).orElse(null);
                if (reached == null) {
                    // Without the repository, no read can prove the issue absent, so the removal waits. At its end, an
                    // admin gets the repository's name.
                    log.warn("Product feedback removal cannot reach its repository: actionId={}", attempt.id());
                    return again(attempt, false);
                }
                place = place.resolved(reached);
                if (!reports.keep(attempt, place)) return new ActionResult.Abandoned();
            }
            if (place.number() == null || place.node() == null) {
                // The issue that has the marker now can be another action's.
                var carrier = carrier(search, place);
                var found = carrier != null && isFree(search, carrier) ? carrier : findMadePrivate(search, place);
                if (found == null && place.number() == null) {
                    // A complete read can still miss an issue that GitHub just created. So only an issue that no write
                    // can have made is absent now; the search for another one goes on until the action expires.
                    if (attempt.writeStarted())
                        return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
                    if (attempt.lookFirst()) return new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
                    // A public issue here is a publication that most reports never had. A private one is the report's
                    // first issue. If the report has a later one, the first one existed, and without its marker nobody
                    // knows where it is, so an admin looks.
                    return carrier == null
                                    && !place.publicIssue()
                                    && knownToOthers(search, other -> other.number() != null)
                            ? new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE)
                            : new ActionResult.Cancelled(ActionStopReason.ABSENT);
                }
                if (found != null) {
                    if (!reports.keepFound(attempt, report, found)) return new ActionResult.Abandoned();
                    place = found;
                }
            }
            if (attempt.attempt() == 1) endSearchForThis(search, place);
            var target = place.publicIssue() && place.node() != null
                    ? destinations
                            .current()
                            .reachPrivateRepository(issues)
                            .filter(ProductFeedbackIssues.Repository::isPrivate)
                            .orElse(null)
                    : null;
            if (target != null) {
                // An earlier attempt, or the reporter's own move, may have moved the issue. Its marker is still in it.
                var moved = findIn(target, search, place);
                if (moved != null) {
                    if (!reports.keepFound(attempt, report, moved)) return new ActionResult.Abandoned();
                    place = moved;
                    target = null;
                }
            }
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            if (target != null) {
                place = IssuePlace.in(target, place.since()).at(updates.transfer(place.issue(), target));
                if (!reports.keep(attempt, place)) return new ActionResult.Abandoned();
            }
            // Both are safe to repeat: an attempt after an unclear answer writes the same text and closes again.
            long number = Objects.requireNonNull(place.number());
            updates.edit(place.home(), number, ERASED, ERASED + ".");
            updates.close(place.home(), number, "not_planned");
            if (place.publicIssue()) {
                // No private repository took it: the scrubbed issue stays public, and so does its edit history.
                log.warn(
                        "Product feedback removal scrubbed a public issue it could not move: actionId={}",
                        attempt.id());
            }
            // The edit removed the marker. Confirm the close by the node that the action kept before that edit.
            String node = place.node();
            if (node == null) return new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
            if (updates.states(List.of(node)).stream().noneMatch(state -> node.equals(state.nodeId()) && !state.open()))
                return again(attempt, true);
            meters.step("cleanup", "ok");
            return new ActionResult.Done(null);
        } catch (ProductFeedbackIssues.Refused refused) {
            // GitHub refuses the step for good: retrying cannot finish it, so an admin takes over now.
            meters.step("cleanup", "refused");
            return new ActionResult.Failed(ActionStopReason.REJECTED);
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends. Before a write that spends no attempt.
            throw limited;
        } catch (RuntimeException failed) {
            log.warn(
                    "Product feedback removal failed: actionId={}, error={}",
                    attempt.id(),
                    failed.getClass().getSimpleName());
            return again(attempt, fenced);
        }
    }

    private ActionResult again(ActionAttempt attempt, boolean fenced) {
        meters.step("cleanup", "retried");
        return fenced || attempt.writeStarted()
                ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }

    /**
     * Reads back a removal that a restore left live. Its edit and close are safe to repeat, so only the move needs proof:
     * the marker in the private repository, then in the issue's own one. A found issue is only located, and the scrub
     * runs after the lift. The scrub removes the marker, so an issue found nowhere may have been scrubbed, maybe after a
     * move that no read can prove. That holds also when the action never kept a number: the restore can have lost the
     * number that the removal kept. So it goes to an admin with what is known. An issue that was never created goes there
     * too, because no read can tell the two apart.
     */
    CheckResult check(ActionCheck check, UUID report) {
        var search = new Search(report, check.id(), IssueActionKeys.marker(check.idempotencyKey()));
        var place = Objects.requireNonNull(reports.place(check.readbackRef()), "A removal has a place");
        if (place.repositoryId() == null || place.installationId() == null) {
            var reached = reach(place).orElse(null);
            // An unreachable repository proves nothing.
            if (reached == null) return new CheckResult.Unknown();
            place = place.resolved(reached);
        }
        // Only a public issue moves, and only to a private repository.
        var destination = destinations.current();
        ProductFeedbackIssues.Repository target = null;
        if (place.publicIssue() && destination.getPrivateRepository() != null) {
            // The app cannot reach the repository that may hold the moved issue, so nothing is proved.
            var reached = destination.reachPrivateRepository(issues);
            if (reached.isEmpty()) return new CheckResult.Unknown();
            target = reached.filter(ProductFeedbackIssues.Repository::isPrivate).orElse(null);
        }
        // A known issue that cannot have moved is where the action says, and its scrub repeats safely.
        if (place.number() != null && target == null) return new CheckResult.Located();
        var found = target == null ? null : findIn(target, search, place);
        if (found == null) found = carrier(search, place);
        return found == null || !isFree(search, found)
                ? new CheckResult.Unprovable(MARKER_REMOVED)
                : new CheckResult.WithFollowUp(new CheckResult.Located(), new FileIssueAdapter.FoundPlace(found));
    }

    /**
     * The scrub of an issue with an unknown marker removes the marker that the search for the first issue reads. When this
     * issue has that marker, the search has its answer. Only the first attempt looks, so a read that fails does not hold
     * the scrub back.
     */
    private void endSearchForThis(Search search, IssuePlace place) {
        if (!search.marker().equals(search.report())) return;
        reports.others(search.report(), search.actionId()).stream()
                .filter(action -> action.key().equals(IssueActionKeys.key(search.report())) && action.endedAt() == null)
                .findFirst()
                .filter(waiting -> byMarker(place.home(), search.report(), place)
                        .filter(first -> Objects.equals(first.number(), place.number()))
                        .isPresent())
                .ifPresent(waiting -> reports.forget(waiting.id()));
    }

    /** The copy in the private destination of a public issue without a number, since a move to private keeps the marker. */
    private @Nullable IssuePlace findMadePrivate(Search search, IssuePlace place) {
        if (place.number() != null || !place.publicIssue()) return null;
        var destination = destinations.current();
        if (destination.getPrivateRepository() == null) return null;
        var target = destination
                .reachPrivateRepository(issues)
                .orElseThrow(() -> new ProductFeedbackIssues.Unknown("The private destination is unreachable", null));
        return target.isPrivate() ? findIn(target, search, place) : null;
    }

    /**
     * Reads which issue in the place's own repository has the marker. A publication from before 1.0 can be known
     * under the report's id only. It carries the marker that all publications of the report shared, so a public
     * repository is also read for that one.
     */
    private @Nullable IssuePlace carrier(Search search, IssuePlace place) {
        var found = byMarker(place.home(), search.marker(), place);
        if (found.isEmpty() && place.publicIssue() && search.marker().equals(search.report()))
            found = byMarker(place.home(), IssueRenderer.earlierPromotionMarker(search.report()), place);
        return found.filter(issue -> place.number() == null || place.number() == issue.number())
                .map(place::at)
                .orElse(null);
    }

    private boolean isFree(Search search, IssuePlace found) {
        return !knownToOthers(search, place -> place.sameIssue(found));
    }

    /** Whether another action of the report keeps such a place. */
    private boolean knownToOthers(Search search, Predicate<IssuePlace> which) {
        return reports.others(search.report(), search.actionId()).stream()
                .map(action -> reports.place(action.place()))
                .anyMatch(place -> place != null && which.test(place));
    }

    /** The copy that a move put in the private destination. An issue that another action has is never this copy. */
    private @Nullable IssuePlace findIn(ProductFeedbackIssues.Repository target, Search search, IssuePlace place) {
        return byMarker(target, search.marker(), place)
                .map(IssuePlace.in(target, place.since())::at)
                .filter(at -> isFree(search, at))
                .orElse(null);
    }

    /**
     * Two issues with one marker are no answer, so neither is taken. An issue whose number is known does not need one.
     * Without a number the read fails, and a later attempt can find a single issue when another action scrubbed its own.
     */
    private Optional<ProductFeedbackIssues.Issue> byMarker(
            ProductFeedbackIssues.Repository repository, UUID marker, IssuePlace place) {
        try {
            return issues.findByMarker(repository, marker.toString(), place.since());
        } catch (ProductFeedbackIssues.Ambiguous several) {
            if (place.number() == null) throw several;
            return Optional.empty();
        }
    }

    /** A known repository ID must still match when the installation ID is missing. */
    private Optional<ProductFeedbackIssues.Repository> reach(IssuePlace place) {
        var destination = destinations.current();
        var reached = place.repository().equalsIgnoreCase(destination.getPrivateRepository())
                ? destination.reachPrivateRepository(issues)
                : issues.repository(place.repository());
        return reached.filter(repository -> place.repositoryId() == null || place.repositoryId() == repository.id());
    }

    /** A removal that ended leaves a step, unless a complete search showed that nothing is left for it. */
    void ended(ActionEnded ended) {
        if (ended.reason() == ActionStopReason.ABSENT) return;
        meters.step("cleanup", "manual");
        log.info(
                "Product feedback removal needs an instance admin: actionId={}, step={}",
                ended.id(),
                step(ended.state()));
    }

    private static ManualStep step(ActionState state) {
        return state == ActionState.DONE ? ManualStep.EDIT_HISTORY : ManualStep.UNFINISHED;
    }

    /**
     * Announces every step that now waits for an instance admin in one email. The removals of one erasure end together,
     * so they arrive in one list.
     */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT2M")
    @SchedulerLock(name = "product-feedback-cleanup", lockAtMostFor = "PT2M", lockAtLeastFor = "PT30S")
    @Transactional
    public void announceDue() {
        List<UUID> waiting = removals.announce(LIMIT);
        if (!waiting.isEmpty())
            events.publishEvent(new ProductFeedbackCleanupNeedsActionEvent(waiting, clock.instant()));
    }

    /** The steps that wait for an instance admin, with what they need to find the issue. */
    @Transactional(readOnly = true)
    public List<ProductFeedbackCleanupActionDTO> needsAction() {
        return removals.steps(LIMIT).stream().map(this::view).toList();
    }

    private ProductFeedbackCleanupActionDTO view(IssueAction action) {
        var place = Objects.requireNonNull(reports.place(action.place()), "A removal has a place");
        return new ProductFeedbackCleanupActionDTO(
                action.id(),
                step(action.state()),
                place.repository(),
                place.number(),
                place.url(),
                IssueRenderer.markerText(IssueActionKeys.marker(action.key())),
                action.createdAt(),
                Objects.requireNonNull(action.endedAt()));
    }

    /** An admin finished the step on GitHub. The action goes with it, and the audit log keeps who and when. */
    @Transactional
    public boolean confirm(UUID id, long accountId) {
        return removals.finishStep(id)
                .map(action -> {
                    var place = Objects.requireNonNull(reports.place(action.place()), "A removal has a place");
                    if (!audit.adminAction(new AdminAction.CleanupConfirmed(
                            accountId, id, step(action.state()).name(), place.repository())))
                        throw new IllegalStateException("The confirmation could not be audited");
                    return true;
                })
                .orElse(false);
    }
}
