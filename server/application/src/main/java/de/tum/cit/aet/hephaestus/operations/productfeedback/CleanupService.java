package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackCleanupNeedsActionEvent;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackCleanupActionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scrubs the issues of erased reports, as outbox actions ({@link CleanupIssueAdapter}). A public issue first moves to the private repository when one can take it; then
 * its title and body are replaced and it is closed. The app cannot delete an issue or its edit history, so each scrubbed
 * issue, and each record that has not finished after {@link #MANUAL_AFTER}, becomes a manual step: the admins get an
 * email, Needs action shows the locator, and the record stays until an admin confirms the step.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
class CleanupService {
    private static final Logger log = LoggerFactory.getLogger(CleanupService.class);
    static final String ERASED = "Erased at the reporter's request";
    static final Duration MANUAL_AFTER = Duration.ofDays(30);
    static final String MARKER_REMOVED = "MARKER_REMOVED";

    private final ProductFeedbackCleanupRepository cleanups;
    private final CleanupRecords records;
    private final DestinationSettings destinations;
    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final TransactionTemplate transactions;
    private final ProductFeedbackMeters meters;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;
    private final Clock clock;

    CleanupService(
            ProductFeedbackCleanupRepository cleanups,
            CleanupRecords records,
            DestinationSettings destinations,
            ProductFeedbackIssues issues,
            ProductFeedbackIssueUpdates updates,
            TransactionTemplate transactions,
            ProductFeedbackMeters meters,
            ApplicationEventPublisher events,
            AuditLog audit,
            Clock clock) {
        this.cleanups = cleanups;
        this.records = records;
        this.destinations = destinations;
        this.issues = issues;
        this.updates = updates;
        this.transactions = transactions;
        this.meters = meters;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** A record as one attempt reads it. The repository is null until the scrub resolves a record kept by name. */
    private record Job(
            UUID id,
            String name,
            ProductFeedbackIssues.@Nullable Repository repository,
            UUID marker,
            @Nullable Long number,
            @Nullable String nodeId,
            boolean publicIssue,
            Instant since,
            Instant createdAt) {
        static Job of(ProductFeedbackCleanup row) {
            return new Job(
                    row.getId(),
                    row.getRepository(),
                    row.getRepositoryId() == null || row.getInstallationId() == null
                            ? null
                            : new ProductFeedbackIssues.Repository(
                                    row.getRepositoryId(),
                                    "",
                                    row.getRepository(),
                                    row.getInstallationId(),
                                    !row.isPublicIssue()),
                    row.getMarker(),
                    row.getIssueNumber(),
                    row.getIssueNodeId(),
                    row.isPublicIssue(),
                    row.getSince(),
                    row.getCreatedAt());
        }

        Job at(ProductFeedbackIssues.Repository resolved) {
            return new Job(id, name, resolved, marker, number, nodeId, publicIssue, since, createdAt);
        }

        ProductFeedbackIssues.Repository home() {
            return Objects.requireNonNull(repository);
        }
    }

    /**
     * Announces every step that now waits for a maintainer in one email. One erasure's records end together, so they
     * arrive in one list. The scrubs themselves are outbox actions ({@link CleanupIssueAdapter}).
     */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT2M")
    @SchedulerLock(name = "product-feedback-cleanup", lockAtMostFor = "PT2M", lockAtLeastFor = "PT30S")
    void announceDue() {
        transactions.executeWithoutResult(status -> {
            List<UUID> waiting = cleanups.unannounced();
            if (waiting.isEmpty()) return;
            Instant now = clock.instant();
            cleanups.markAnnounced(waiting, now);
            events.publishEvent(new ProductFeedbackCleanupNeedsActionEvent(waiting, now));
        });
    }

    /** One attempt of a record's scrub. A record that is gone, or already waits for a maintainer, needs nothing. */
    ActionResult clean(ActionAttempt attempt, UUID recordId) {
        Job job = job(recordId);
        if (job == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        // The action expires at this time too, and the outbox starts no attempt after it. This check covers an attempt
        // that it claimed just before. After a write, the search for the earlier issues is done, so only this record
        // goes to a maintainer.
        if (!job.createdAt().plus(MANUAL_AFTER).isAfter(clock.instant())) {
            if (attempt.writeStarted()) handOver(job.id(), ProductFeedbackCleanup.ManualStep.UNFINISHED);
            return new ActionResult.Cancelled(ActionStopReason.EXPIRED);
        }
        boolean fenced = false;
        try {
            if (job.repository() == null) {
                var resolved = reach(job).orElse(null);
                if (resolved == null) {
                    // Without the repository, no read can prove the issue absent. The record waits, and after
                    // MANUAL_AFTER a maintainer takes it with the repository name as its locator.
                    meters.step("cleanup", "retried");
                    log.warn("Product feedback cleanup cannot reach its repository: cleanupId={}", job.id());
                    return attempt.writeStarted()
                            ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                            : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
                }
                resolved(job.id(), resolved);
                job = job.at(resolved);
            }
            // The scrub removes the marker that this search starts from, so it runs only before the first write.
            if (!attempt.writeStarted()) keepEarlierIssues(job);
            Long number = job.number();
            String nodeId = job.nodeId();
            var repository = job.home();
            boolean publicIssue = job.publicIssue();
            if (number == null || nodeId == null) {
                var found = findIssue(repository, number, job);
                if (found == null && number == null && publicIssue) {
                    // A move to private keeps the marker, so a public issue is absent only if the private destination
                    // does not hold it either.
                    var privateDestination = privateDestination();
                    found = privateDestination == null ? null : findMoved(privateDestination, job);
                    if (found != null) {
                        repository = Objects.requireNonNull(privateDestination);
                        publicIssue = false;
                    }
                }
                if (found == null && number == null) {
                    // A complete read found no issue, and none was remembered: the create never reached GitHub. This
                    // holds because the number is remembered before the scrub removes the marker. A restore can lose
                    // that, so a restored scrub ends at its check instead (MARKER_REMOVED).
                    done(job.id());
                    return new ActionResult.Done(null);
                }
                if (found != null) {
                    // Kept before the scrub removes the marker, so a later attempt can still move the issue.
                    number = found.number();
                    nodeId = found.nodeId();
                    remember(job.id(), repository, number, nodeId, publicIssue);
                }
            }
            long issueNumber = Objects.requireNonNull(number);
            boolean moved = !publicIssue;
            ProductFeedbackIssues.Repository target = null;
            if (publicIssue && nodeId != null) {
                target = destinations
                        .current()
                        .reachPrivateRepository(issues)
                        .filter(ProductFeedbackIssues.Repository::isPrivate)
                        .orElse(null);
            }
            if (target != null && attempt.writeStarted()) {
                // An earlier attempt may have moved the issue: its marker is still in it, since no edit ran yet.
                var transferred = findMoved(target, job);
                if (transferred != null) {
                    remember(job.id(), target, transferred.number(), transferred.nodeId(), false);
                    repository = target;
                    issueNumber = transferred.number();
                    target = null;
                    moved = true;
                }
            }
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            if (target != null) {
                var transferred = updates.transfer(
                        new ProductFeedbackIssues.Issue(issueNumber, Objects.requireNonNull(nodeId), ""), target);
                remember(job.id(), target, transferred.number(), transferred.nodeId(), false);
                repository = target;
                issueNumber = transferred.number();
                moved = true;
            }
            // Both are safe to repeat: an attempt after an unclear answer writes the same text and closes again.
            updates.edit(repository, issueNumber, ERASED, ERASED + ".");
            updates.close(repository, issueNumber, "not_planned");
            if (!moved) {
                // No private repository took it: the scrubbed issue stays public, and so does its edit history.
                log.warn("Product feedback cleanup scrubbed a public issue it could not move: cleanupId={}", job.id());
            }
            // The text is gone, but the edit history still shows it; only a maintainer can delete that.
            handOver(job.id(), ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
            meters.step("cleanup", "ok");
            return new ActionResult.Done(null);
        } catch (ProductFeedbackIssues.Refused refused) {
            // GitHub refuses the step for good: retrying cannot finish it, so a maintainer takes over now.
            meters.step("cleanup", "refused");
            if (fenced || attempt.writeStarted()) handOver(job.id(), ProductFeedbackCleanup.ManualStep.UNFINISHED);
            return new ActionResult.Failed(ActionStopReason.REJECTED);
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends. Before a write that spends no attempt.
            throw limited;
        } catch (RuntimeException failed) {
            meters.step("cleanup", "retried");
            log.warn(
                    "Product feedback cleanup failed: cleanupId={}, error={}",
                    job.id(),
                    failed.getClass().getSimpleName());
            return fenced || attempt.writeStarted()
                    ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                    : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        }
    }

    private @Nullable Job job(UUID recordId) {
        return transactions.execute(status -> cleanups.findById(recordId)
                .filter(row -> row.getManualSince() == null)
                .map(Job::of)
                .orElse(null));
    }

    /** Where a restore check found the issue, for the record. */
    record FoundIssue(ProductFeedbackIssues.Repository repository, long number, String nodeId, boolean publicIssue)
            implements RestoreFollowUp.Data {}

    /**
     * Reads back a scrub that a restore left live. Its edit and close are safe to repeat, so only the move needs proof:
     * the marker in the private repository, then in the record's own one. A found issue is only located, and the scrub
     * runs after the lift. The scrub removes the marker, so an issue found nowhere may have been scrubbed, maybe after
     * a move that no read can prove. That holds also when the record never remembered a number: the restore can have
     * lost the number that the scrub remembered. So it goes to a maintainer with its locator, as an unfinished scrub
     * does. A record whose issue was never created goes there too, because no read can tell the two apart.
     */
    CheckResult check(UUID recordId) {
        Job job = job(recordId);
        // The attempt after the lift finds no record and writes nothing.
        if (job == null) return new CheckResult.Absent();
        if (job.repository() == null) {
            // A record kept by name: an unreachable repository proves nothing.
            var resolved = reach(job);
            if (resolved.isEmpty()) return new CheckResult.Unknown();
            job = job.at(resolved.get());
        }
        // Only a public issue moves, and only to a private repository, as the scrub requires.
        var destination = destinations.current();
        ProductFeedbackIssues.Repository target = null;
        if (job.publicIssue() && destination.getPrivateRepository() != null) {
            // The app cannot reach the repository that may hold the moved issue, so nothing is proved.
            var reached = destination.reachPrivateRepository(issues);
            if (reached.isEmpty()) return new CheckResult.Unknown();
            target = reached.filter(ProductFeedbackIssues.Repository::isPrivate).orElse(null);
        }
        // A known issue that cannot have moved is where the record says, and its scrub repeats safely.
        if (job.number() != null && target == null) return new CheckResult.Located();
        if (target != null) {
            var moved = findMoved(target, job);
            if (moved != null)
                return new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new FoundIssue(target, moved.number(), moved.nodeId(), false));
        }
        var found = findIssue(job.home(), job.number(), job);
        if (found != null)
            return new CheckResult.WithFollowUp(
                    new CheckResult.Located(),
                    new FoundIssue(job.home(), found.number(), found.nodeId(), job.publicIssue()));
        return new CheckResult.Unprovable(MARKER_REMOVED);
    }

    /**
     * Keeps a record for each private issue that the report had before this one. Each publication creates a public issue
     * whose marker derives from the private issue that it starts from, and a move to private keeps that marker. The
     * filing names only the private issue of its last publication, under the report's own marker. So the search starts
     * at that marker, which the first private issue carries, and follows the publications to the record's issue.
     *
     * <p>If an issue on this way is gone, no read can find the ones after it, so a maintainer gets the marker of the
     * missing one. The records and that step commit together, after all reads: a scrub removes the marker of its issue.
     */
    private void keepEarlierIssues(Job job) {
        if (!mayHaveEarlierIssues(job)) return;
        long own = Objects.requireNonNull(job.number());
        var earlier = new ArrayList<Carried>();
        UUID marker = job.marker();
        Carried next = carrying(marker, job);
        while (next != null && next.number() != own && !contains(earlier, next.number())) {
            earlier.add(next);
            marker = IssueRenderer.promotionMarker(job.marker(), next.issue().nodeId());
            next = carrying(marker, job);
            // An older publication carries the marker that all publications of the report shared.
            if (next == null) next = carrying(IssueRenderer.earlierPromotionMarker(job.marker()), job);
        }
        UUID missing = next != null && next.number() == own ? null : marker;
        if (earlier.isEmpty() && missing == null) return;
        transactions.executeWithoutResult(status -> {
            // Another attempt may have run if this one lost its lease during the reads. If it kept the records, or its
            // scrub removed the marker, this result is out of date.
            boolean open = cleanups.lock(job.id())
                    .filter(row -> row.getManualSince() == null)
                    .isPresent();
            if (!open || !mayHaveEarlierIssues(job)) return;
            for (Carried issue : earlier)
                records.keepEarlierIssue(job.home(), issue.marker(), issue.issue(), job.since(), job.createdAt());
            if (missing != null) askFor(missing, job);
        });
    }

    /** An issue of the report, with the marker that found it. */
    private record Carried(UUID marker, ProductFeedbackIssues.Issue issue) {
        long number() {
            return issue.number();
        }
    }

    private @Nullable Carried carrying(UUID marker, Job job) {
        return issues.findByMarker(job.home(), marker.toString(), job.since())
                .map(issue -> new Carried(marker, issue))
                .orElse(null);
    }

    private static boolean contains(List<Carried> issues, long number) {
        return issues.stream().anyMatch(issue -> issue.number() == number);
    }

    /**
     * Whether the report may have private issues that no record names. Only a private record with a known issue under
     * the report's own marker can follow others. Another private record with that marker shows that the search is done.
     * A public one does not: a record kept before this release names a published issue by the report's marker.
     */
    private boolean mayHaveEarlierIssues(Job job) {
        return !job.publicIssue()
                && job.number() != null
                && !IssueRenderer.isPromotionMarker(job.marker())
                && !Boolean.TRUE.equals(transactions.execute(
                        status -> cleanups.existsByMarkerAndPublicIssueFalseAndIdNot(job.marker(), job.id())));
    }

    /** Asks a maintainer to look for the issue that carries the marker, since the app could not find it. */
    private void askFor(UUID marker, Job job) {
        var repository = job.home();
        var row = new ProductFeedbackCleanup(
                repository.fullName(),
                repository.id(),
                repository.installationId(),
                marker,
                null,
                false,
                job.since(),
                job.createdAt());
        needsMaintainer(row, ProductFeedbackCleanup.ManualStep.UNFINISHED, clock.instant());
        cleanups.save(row);
    }

    /** Records where a restore check found the issue, in the settle transaction. */
    void located(UUID recordId, FoundIssue found) {
        remember(recordId, found.repository(), found.number(), found.nodeId(), found.publicIssue());
    }

    /** Locks the record, before the outbox locks its action to end it. */
    void hold(UUID recordId) {
        cleanups.lock(recordId);
    }

    /**
     * A scrub that ends unfinished, after {@link #MANUAL_AFTER} or its attempts, goes to a maintainer. One that ends
     * before its first write may not have finished the search for the report's earlier issues. If no record shows that it
     * did, a maintainer also gets the marker to look for. An {@link ActionState#UNCERTAIN} end gives no marker: it follows
     * a write, and so a finished search, or a restore check, which does not say whether a search ran.
     */
    void ended(UUID recordId, ActionState state) {
        if (state == ActionState.DONE) return;
        transactions.executeWithoutResult(status -> cleanups.findById(recordId)
                .filter(row -> row.getManualSince() == null)
                .ifPresent(row -> {
                    Job job = Job.of(row);
                    if (state != ActionState.UNCERTAIN && job.repository() != null && mayHaveEarlierIssues(job))
                        askFor(job.marker(), job);
                    needsMaintainer(row, ProductFeedbackCleanup.ManualStep.UNFINISHED, clock.instant());
                }));
    }

    /**
     * Reads the record's issue back in its own repository by the one marker that the issue carries ({@link
     * CleanupRecords}). Other issues of the report carry other markers, so the read never finds one of them. Two issues
     * with that marker are no answer: the read throws, so neither is taken. A record kept before this release names a
     * published issue by the report's id, and that issue carries the report's earlier promotion marker. So a public
     * repository is also read for that marker. The private destination never is: a copy that the reporter made private
     * keeps it.
     */
    private ProductFeedbackIssues.@Nullable Issue findIssue(
            ProductFeedbackIssues.Repository repository, @Nullable Long number, Job job) {
        var found = issues.findByMarker(repository, job.marker().toString(), job.since());
        if (found.isEmpty() && job.publicIssue())
            found = issues.findByMarker(
                    repository,
                    IssueRenderer.earlierPromotionMarker(job.marker()).toString(),
                    job.since());
        return found.filter(issue -> number == null || issue.number() == number).orElse(null);
    }

    /**
     * Reads back the copy of the record's public issue that a move put in the private destination. An issue there that
     * another record names is that record's issue, never this copy. A record kept before this release names a published
     * issue by the report's id, which the report's closed private issue also carries, and that issue has its own record.
     */
    private ProductFeedbackIssues.@Nullable Issue findMoved(ProductFeedbackIssues.Repository target, Job job) {
        return issues.findByMarker(target, job.marker().toString(), job.since())
                .filter(issue -> !Boolean.TRUE.equals(transactions.execute(status ->
                        cleanups.existsByRepositoryIdAndIssueNumberAndIdNot(target.id(), issue.number(), job.id()))))
                .orElse(null);
    }

    /**
     * The private destination, which keeps the marker of an issue that a move put there. Null when none is set or it is
     * not private, so no move can have reached it. One that the app cannot reach proves nothing, so the read throws.
     */
    private ProductFeedbackIssues.@Nullable Repository privateDestination() {
        var destination = destinations.current();
        if (destination.getPrivateRepository() == null) return null;
        var reached = destination
                .reachPrivateRepository(issues)
                .orElseThrow(() -> new ProductFeedbackIssues.Unknown("The private destination is unreachable", null));
        return reached.isPrivate() ? reached : null;
    }

    /** The repository of a record kept by name. The name of the private destination must still lead to that one. */
    private Optional<ProductFeedbackIssues.Repository> reach(Job job) {
        var destination = destinations.current();
        return job.name().equalsIgnoreCase(destination.getPrivateRepository())
                ? destination.reachPrivateRepository(issues)
                : issues.repository(job.name());
    }

    /** Keeps the ids that the scrub resolved for a record kept by name, before it reads the repository. */
    private void resolved(UUID id, ProductFeedbackIssues.Repository repository) {
        transactions.executeWithoutResult(status -> cleanups.findById(id).ifPresent(row -> {
            row.setRepository(repository.fullName());
            row.setRepositoryId(repository.id());
            row.setInstallationId(repository.installationId());
        }));
    }

    /**
     * Keeps where the record's issue is. A private record that knew no issue was kept for a filing before its private
     * issue existed, under the report's own marker. Finding that issue gives its node id, from which a publication's
     * marker derives, so its promotion records are kept now ({@link CleanupRecords#keepPromotionsOfFound}).
     */
    private void remember(
            UUID id, ProductFeedbackIssues.Repository repository, long number, String nodeId, boolean publicIssue) {
        transactions.executeWithoutResult(status -> cleanups.findById(id).ifPresent(row -> {
            if (row.getIssueNumber() == null && row.getIssueNodeId() == null && !row.isPublicIssue() && !publicIssue)
                records.keepPromotionsOfFound(row.getMarker(), nodeId, row.getSince());
            row.setRepository(repository.fullName());
            row.setRepositoryId(repository.id());
            row.setInstallationId(repository.installationId());
            row.setIssueNumber(number);
            row.setIssueNodeId(nodeId);
            row.setPublicIssue(publicIssue);
        }));
    }

    private void done(UUID id) {
        transactions.executeWithoutResult(status -> cleanups.deleteById(id));
    }

    private void handOver(UUID id, ProductFeedbackCleanup.ManualStep step) {
        transactions.executeWithoutResult(
                status -> cleanups.findById(id).ifPresent(row -> needsMaintainer(row, step, clock.instant())));
    }

    private void needsMaintainer(ProductFeedbackCleanup row, ProductFeedbackCleanup.ManualStep step, Instant now) {
        row.setManualStep(step);
        row.setManualSince(now);
        meters.step("cleanup", "manual");
        log.info("Product feedback cleanup needs a maintainer: cleanupId={}, step={}", row.getId(), step);
    }

    /** The steps that wait for a maintainer, with what they need to find the issue. */
    @Transactional(readOnly = true)
    public List<ProductFeedbackCleanupActionDTO> needsAction() {
        return cleanups.findTop100ByManualSinceNotNullOrderByManualSinceDesc().stream()
                .map(row -> new ProductFeedbackCleanupActionDTO(
                        row.getId(),
                        Objects.requireNonNull(row.getManualStep()),
                        row.getRepository(),
                        row.getIssueNumber(),
                        row.getIssueNumber() == null
                                ? null
                                : "https://github.com/" + row.getRepository() + "/issues/" + row.getIssueNumber(),
                        IssueRenderer.markerText(row.getMarker()),
                        row.getCreatedAt(),
                        Objects.requireNonNull(row.getManualSince())))
                .toList();
    }

    /** An admin finished the manual step on GitHub; the locator goes with it, and the audit log keeps who and when. */
    @Transactional
    public boolean confirm(UUID id, long accountId) {
        return cleanups.findByIdAndManualSinceNotNull(id)
                .map(row -> {
                    cleanups.delete(row);
                    if (!audit.adminAction(new AdminAction.CleanupConfirmed(
                            accountId, id, String.valueOf(row.getManualStep()), row.getRepository())))
                        throw new IllegalStateException("The confirmation could not be audited");
                    return true;
                })
                .orElse(false);
    }
}
