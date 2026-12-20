package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProductFeedbackIssues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Follows filed issues by polling, so product feedback stays out of the workspace webhook path. It tells the reporter
 * when the issue changes, and it handles a maintainer's {@code /publish} on a private issue.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
class FollowService {
    private static final Logger log = LoggerFactory.getLogger(FollowService.class);
    static final Duration PRIVATE_INTERVAL = Duration.ofMinutes(5);
    static final Duration PUBLIC_INTERVAL = Duration.ofMinutes(30);
    private static final Set<String> MAY_PUBLISH = Set.of("write", "admin");
    /** How long a {@code /publish} waits while filing is paused. */
    private static final Duration PAUSED_WAIT = Duration.ofMinutes(1);

    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackRepository feedback;
    private final DestinationSettings destinations;
    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final RoutingService routing;
    private final ProductFeedbackConsentRepository consents;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final ProductFeedbackMeters meters;
    private final FileIssueQueue queue;
    private final Clock clock;

    FollowService(
            ProductFeedbackFilingRepository filings,
            ProductFeedbackRepository feedback,
            DestinationSettings destinations,
            ProductFeedbackIssues issues,
            ProductFeedbackIssueUpdates updates,
            RoutingService routing,
            ProductFeedbackConsentRepository consents,
            ApplicationEventPublisher events,
            TransactionTemplate transactions,
            ProductFeedbackMeters meters,
            FileIssueQueue queue,
            Clock clock) {
        this.filings = filings;
        this.feedback = feedback;
        this.destinations = destinations;
        this.issues = issues;
        this.updates = updates;
        this.routing = routing;
        this.consents = consents;
        this.events = events;
        this.transactions = transactions;
        this.meters = meters;
        this.queue = queue;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT90S")
    @SchedulerLock(name = "product-feedback-follow", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    void followDue() {
        Instant now = clock.instant();
        List<ProductFeedbackFiling> due =
                filings.dueForFollowUp(now.minus(PRIVATE_INTERVAL), now.minus(PUBLIC_INTERVAL));
        if (due.isEmpty()) return;
        Map<String, ProductFeedbackIssues.IssueState> states = new HashMap<>();
        try {
            for (var state : updates.states(due.stream()
                    .map(f -> Objects.requireNonNull(f.getIssueNodeId()))
                    .toList())) states.put(state.nodeId(), state);
        } catch (RuntimeException failed) {
            meters.step("follow", "failed");
            log.warn(
                    "Product feedback follow-up failed: error={}",
                    failed.getClass().getSimpleName());
            return;
        }
        for (ProductFeedbackFiling row : due) {
            transactions.executeWithoutResult(status -> filings.lock(row.getFeedbackId())
                    .filter(filing -> filing.getState() == FilingState.FILED
                            && Objects.equals(filing.getIssueNodeId(), row.getIssueNodeId()))
                    .ifPresent(filing -> apply(filing, states.get(filing.getIssueNodeId()))));
        }
        meters.step("follow", "ok");
    }

    private void apply(ProductFeedbackFiling filing, ProductFeedbackIssues.@Nullable IssueState state) {
        Instant now = clock.instant();
        filing.setFollowedAt(now);
        if (state == null) return;
        ProductFeedback report = feedback.findById(filing.getFeedbackId()).orElseThrow();
        long seen = filing.getLastCommentId() == null ? 0 : filing.getLastCommentId();
        boolean commented = false;
        long newest = seen;
        for (var comment : state.comments()) {
            if (comment.id() <= seen) continue;
            newest = Math.max(newest, comment.id());
            if (comment.byApp()) continue;
            if (!filing.publicRoute()
                    && comment.body().strip().toLowerCase(Locale.ROOT).startsWith("/publish")) {
                // Recorded before anything acts on it, so the cursor and the command commit together.
                if (filing.getPublishRequestedBy() == null) {
                    filing.setPublishRequestedBy(comment.authorLogin());
                    // An earlier command whose issue may exist keeps its date: it bounds the search for that issue.
                    if (filing.getPublishRequestedAt() == null) filing.setPublishRequestedAt(now);
                    queue.publish(
                            filing.getFeedbackId(),
                            now,
                            report.getAccountId(),
                            Objects.requireNonNull(report.getCreatedAt()));
                }
            } else if (filing.publicRoute()) {
                commented = true;
            }
        }
        filing.setLastCommentId(newest == 0 ? null : newest);
        String url = Objects.requireNonNull(filing.getIssueUrl());
        if (commented) notify(filing, report, ProductFeedbackUpdatedEvent.Kind.COMMENTED, url, now);
        boolean wasOpen = !Boolean.FALSE.equals(filing.getIssueOpen());
        if (wasOpen && !state.open()) {
            String reason = state.stateReason() == null
                    ? "completed"
                    : state.stateReason().toLowerCase(Locale.ROOT);
            var kind = switch (reason) {
                case "not_planned" -> ProductFeedbackUpdatedEvent.Kind.CLOSED_NOT_PLANNED;
                case "duplicate" -> ProductFeedbackUpdatedEvent.Kind.DUPLICATE;
                default -> ProductFeedbackUpdatedEvent.Kind.CLOSED_COMPLETED;
            };
            notify(filing, report, kind, url, now);
            filing.setIssueStateReason(reason);
        } else if (!wasOpen && state.open()) {
            notify(filing, report, ProductFeedbackUpdatedEvent.Kind.REOPENED, url, now);
            filing.setIssueStateReason(null);
        }
        filing.setIssueOpen(state.open());
        filing.setUpdatedAt(now);
    }

    private void notify(
            ProductFeedbackFiling filing,
            ProductFeedback report,
            ProductFeedbackUpdatedEvent.Kind kind,
            String url,
            Instant now) {
        boolean isPublic = filing.publicRoute();
        events.publishEvent(new ProductFeedbackUpdatedEvent(
                filing.getFeedbackId(), report.getAccountId(), kind, isPublic ? url : null, isPublic, now));
    }

    /**
     * Publishes a private report as a new public issue, as one attempt of its outbox action ({@link
     * PublishReportAdapter}). The commenter needs write access on both repositories, read live; the reporter must have
     * allowed public; and the report needs a model draft. The command never overrides consent, security, the risk latch
     * or abuse. The recipient is frozen before the first write, so an attempt after one whose write may have reached
     * GitHub looks for the issue there before it writes again.
     */
    ActionResult publish(ActionAttempt attempt, UUID feedbackId) {
        if (destinations.current().isPaused()) return new ActionResult.Defer(PAUSED_WAIT);
        boolean fenced = false;
        try {
            var plan = transactions.execute(status -> plan(feedbackId));
            if (plan == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            String marker = IssueRenderer.promotionMarker(feedbackId).toString();
            var publicRepository = plan.publicRepository();
            ProductFeedbackIssues.Issue issue = plan.frozen() && publicRepository != null
                    ? issues.findByMarker(publicRepository, marker, plan.since())
                            .orElse(null)
                    : null;
            boolean created = issue == null;
            if (issue == null) {
                String refusal = plan.refusal();
                if (refusal == null
                        && (!MAY_PUBLISH.contains(
                                        updates.permission(Objects.requireNonNull(publicRepository), plan.login()))
                                || !MAY_PUBLISH.contains(updates.permission(plan.privateRepository(), plan.login())))) {
                    refusal = "Only someone with write access to both repositories can publish this report.";
                }
                if (refusal != null || publicRepository == null) {
                    if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
                    fenced = true;
                    comment(attempt, plan, Objects.requireNonNull(refusal));
                    meters.promotion("refused");
                    clearRequest(feedbackId);
                    return new ActionResult.Done(null);
                }
                if (!plan.frozen()
                        && !Boolean.TRUE.equals(transactions.execute(status -> freeze(feedbackId, publicRepository))))
                    return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
                String type = issues.issueTypes(publicRepository).contains(plan.type()) ? plan.type() : null;
                if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
                fenced = true;
                issue = issues.create(publicRepository, plan.title(), plan.body(), type);
            } else if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            var published = issue;
            var recipient = Objects.requireNonNull(publicRepository);
            comment(attempt, plan, "Published as " + recipient.fullName() + "#" + published.number() + ".");
            updates.close(plan.privateRepository(), plan.privateNumber(), "completed");
            transactions.executeWithoutResult(status -> filings.lock(feedbackId).ifPresent(filing -> {
                Instant now = clock.instant();
                filing.keepPredecessor();
                filing.apply(FilingLifecycle.Event.ROUTE_CHANGED_ON_GITHUB);
                filing.setRoute(FilingRoute.PUBLIC);
                filing.setReason(FilingReason.NONE);
                filing.setRepository(recipient.fullName());
                filing.setRepositoryId(recipient.id());
                filing.setRepositoryNodeId(recipient.nodeId());
                filing.setInstallationId(recipient.installationId());
                filing.setIssueNumber(published.number());
                filing.setIssueNodeId(published.nodeId());
                filing.setIssueUrl(published.url());
                filing.setIssueOpen(true);
                filing.setIssueStateReason(null);
                // A recovered issue can predate this render. Never label the private copy as the new public issue.
                filing.setIssueTitle(created ? plan.title() : null);
                filing.setIssueText(created ? plan.shown() : null);
                filing.setLastCommentId(null);
                clear(filing);
                filing.setFollowedAt(now);
                filing.setUpdatedAt(now);
                ProductFeedback report =
                        feedback.findById(filing.getFeedbackId()).orElseThrow();
                notify(filing, report, ProductFeedbackUpdatedEvent.Kind.PUBLISHED, published.url(), now);
            }));
            meters.promotion("published");
            return new ActionResult.Done(published.url());
        } catch (ProductFeedbackIssues.Held held) {
            return new ActionResult.Defer(FileIssueAdapter.HELD_WAIT);
        } catch (RuntimeException failed) {
            meters.failed(failed);
            meters.promotion("failed");
            log.warn(
                    "Product feedback promotion failed: feedbackId={}, error={}",
                    feedbackId,
                    failed.getClass().getSimpleName());
            // GitHub may hold what this attempt wrote: the next one looks in the frozen recipient before it writes.
            return fenced || attempt.writeStarted()
                    ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                    : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        }
    }

    /** Where a restore check found a published issue: the recipient that the attempt after the lift reads. */
    record FoundRecipient(ProductFeedbackIssues.Repository repository) implements RestoreFollowUp.Data {}

    /**
     * Reads back a {@code /publish} that a restore left live: the promotion marker in the frozen recipient, or in the
     * public destination when the freeze was lost with the issue. A found issue is only located, since the comment and
     * the close on the private issue may not have run. The recipient is frozen, so the attempt after the lift finds the
     * issue and writes only those two.
     */
    CheckResult checkPublish(UUID feedbackId, Instant requestedAt) {
        var filing = transactions.execute(status -> filings.findById(feedbackId).orElse(null));
        if (filing == null) return new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name());
        Instant earlier = filing.getPublishRequestedAt();
        Instant since = (earlier != null && earlier.isBefore(requestedAt) ? earlier : requestedAt).minusSeconds(60);
        var frozen = frozenRecipient(filing);
        String current = destinations.current().getPublicRepository();
        var recipient = frozen != null ? frozen : currentRecipient(current);
        // Without a public destination nothing was published; an unreachable one may hold the issue.
        if (recipient == null) return current == null ? new CheckResult.Absent() : new CheckResult.Unknown();
        if (issues.findByMarker(
                        recipient, IssueRenderer.promotionMarker(feedbackId).toString(), since)
                .isEmpty()) return new CheckResult.Absent();
        return frozen != null
                ? new CheckResult.Located()
                : new CheckResult.WithFollowUp(new CheckResult.Located(), new FoundRecipient(recipient));
    }

    /** Freezes the recipient that a restore check found the issue in, in the settle transaction. */
    void publishLocated(UUID feedbackId, FoundRecipient found) {
        freeze(feedbackId, found.repository());
    }

    /**
     * Comments on the private issue once. The comment carries the command's marker, so an attempt after one whose write
     * may have reached GitHub looks for it before it comments again.
     */
    private void comment(ActionAttempt attempt, Plan plan, String text) {
        String marker = "<!-- hephaestus-publish:" + attempt.idempotencyKey() + " -->";
        if (updates.states(List.of(plan.privateNodeId())).stream()
                .flatMap(state -> state.comments().stream())
                .anyMatch(comment -> comment.byApp() && comment.body().contains(marker))) return;
        updates.comment(plan.privateRepository(), plan.privateNumber(), text + "\n\n" + marker);
    }

    /**
     * Ends the command with its action. A command that did not complete is released, so a later {@code /publish} can
     * ask again. The frozen recipient and the first command's date stay: an earlier attempt may have created the issue,
     * so a later command looks for it there first, and an erasure finds it.
     */
    void publishEnded(UUID feedbackId, ActionState state) {
        if (state == ActionState.DONE) return;
        transactions.executeWithoutResult(
                status -> filings.lock(feedbackId).ifPresent(filing -> filing.setPublishRequestedBy(null)));
    }

    /** False when the report is gone, so nothing is written for an erased report. */
    private boolean freeze(UUID feedbackId, ProductFeedbackIssues.Repository recipient) {
        return filings.lock(feedbackId)
                .map(filing -> {
                    filing.setPromotionRepository(recipient.fullName());
                    filing.setPromotionRepositoryId(recipient.id());
                    filing.setPromotionInstallationId(recipient.installationId());
                    filing.setPromotionRepositoryNodeId(recipient.nodeId());
                    return true;
                })
                .orElse(false);
    }

    private void clearRequest(UUID feedbackId) {
        transactions.executeWithoutResult(status -> filings.lock(feedbackId).ifPresent(FollowService::clear));
    }

    private static void clear(ProductFeedbackFiling filing) {
        filing.setPublishRequestedBy(null);
        filing.setPublishRequestedAt(null);
        filing.setPromotionRepository(null);
        filing.setPromotionRepositoryId(null);
        filing.setPromotionInstallationId(null);
        filing.setPromotionRepositoryNodeId(null);
    }

    private record Plan(
            String login,
            ProductFeedbackIssues.Repository privateRepository,
            long privateNumber,
            String privateNodeId,
            ProductFeedbackIssues.@Nullable Repository publicRepository,
            boolean frozen,
            @Nullable String refusal,
            String title,
            String body,
            String shown,
            @Nullable String type,
            Instant since) {}

    /** Decides what the command publishes where, with no GitHub write. Its action keeps it to one attempt at a time. */
    private @Nullable Plan plan(UUID feedbackId) {
        ProductFeedbackFiling filing = filings.lock(feedbackId).orElse(null);
        String login = filing == null ? null : filing.getPublishRequestedBy();
        Instant requested = filing == null ? null : filing.getPublishRequestedAt();
        if (filing == null || login == null || requested == null) return null;
        if (filing.getState() != FilingState.FILED || filing.publicRoute()) {
            clear(filing);
            return null;
        }
        var privateRepository = new ProductFeedbackIssues.Repository(
                Objects.requireNonNull(filing.getRepositoryId()),
                Objects.requireNonNull(filing.getRepositoryNodeId()),
                Objects.requireNonNull(filing.getRepository()),
                Objects.requireNonNull(filing.getInstallationId()),
                true);
        long number = Objects.requireNonNull(filing.getIssueNumber());
        Instant since = requested.minusSeconds(60);
        Draft draft = filing.getDraftedAt() == null ? null : routing.read(filing.getDraft());
        boolean consentCurrent = filing.getConsentId() != null
                && consents.findById(filing.getConsentId())
                        .filter(row ->
                                row.getNoticeVersion() == destinations.current().getNoticeVersion())
                        .isPresent();
        FilingReason refused =
                RoutingGate.refusePromotion(filing.isAllowPublic() && consentCurrent, draft, filing.isRiskLatch());
        var frozenRecipient = frozenRecipient(filing);
        boolean frozen = frozenRecipient != null;
        String current = destinations.current().getPublicRepository();
        var publicRepository = frozen ? frozenRecipient : currentRecipient(current);
        // A frozen recipient is always reconciled; after an absent result, one that is no longer the destination is
        // refused, never written to.
        if (refused == null
                && (publicRepository == null
                        || current == null
                        || !publicRepository.fullName().equalsIgnoreCase(current))) {
            refused = FilingReason.DESTINATION_UNAVAILABLE;
        }
        if (refused != null || draft == null || publicRepository == null)
            return new Plan(
                    login,
                    privateRepository,
                    number,
                    Objects.requireNonNull(filing.getIssueNodeId()),
                    publicRepository,
                    frozen,
                    refusalText(refused),
                    "",
                    "",
                    "",
                    null,
                    since);
        ProductFeedback report = feedback.findById(filing.getFeedbackId()).orElseThrow();
        var rendered = IssueRenderer.render(
                draft,
                new IssueRenderer.Context(
                        report.getAppVersion(), filing.getPageRoute(), null, filing.getDraftedAt() != null),
                publicRepository.fullName(),
                null,
                null,
                null,
                IssueRenderer.promotionMarker(feedbackId).toString(),
                routing.version());
        return new Plan(
                login,
                privateRepository,
                number,
                Objects.requireNonNull(filing.getIssueNodeId()),
                publicRepository,
                frozen,
                null,
                rendered.title(),
                rendered.body(),
                rendered.shown(),
                draft.type() == Draft.Type.BUG ? "Bug" : "Feature",
                since);
    }

    private ProductFeedbackIssues.@Nullable Repository currentRecipient(@Nullable String name) {
        return name == null ? null : issues.repository(name).orElse(null);
    }

    /** The repository an earlier attempt froze; reconciliation addresses it by ID, so a rename does not lose it. */
    private static ProductFeedbackIssues.@Nullable Repository frozenRecipient(ProductFeedbackFiling filing) {
        String name = filing.getPromotionRepository();
        Long id = filing.getPromotionRepositoryId();
        Long installation = filing.getPromotionInstallationId();
        String node = filing.getPromotionRepositoryNodeId();
        if (name == null || id == null || installation == null || node == null) return null;
        return new ProductFeedbackIssues.Repository(id, node, name, installation, false);
    }

    private static String refusalText(@Nullable FilingReason reason) {
        return switch (reason == null ? FilingReason.NO_DRAFT : reason) {
            case OPTED_OUT -> "The reporter did not allow public, so this report stays private.";
            case SECURITY -> "Security reports stay private.";
            case REDACTION, ABOUT_PERSON -> "Personal data was found in this report, so it stays private.";
            case ABUSE -> "This report was marked as abuse, so it stays private.";
            case NO_DRAFT ->
                "This report has no model draft to publish. File a new issue by hand if it should be public.";
            default -> "This report cannot be published now: no public repository is reachable.";
        };
    }
}
