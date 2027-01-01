package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackSubmittedEvent;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Routes reports to GitHub, one at a time per instance. Routing freezes the target and the payload, then hands the
 * report to the outbox as one {@code file_issue} action ({@link FileIssueAdapter}), which writes it and reads it back
 * by its marker. The report records the action's end in the same transaction. A report that is not on GitHub stays
 * saved for the admins.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
class FilingService {
    private static final Logger log = LoggerFactory.getLogger(FilingService.class);
    /**
     * Lets one replica claim or hand over at a time, so the hourly limit, which counts the stored filings of the
     * organization, holds over all replicas.
     */
    private static final long PACE_LOCK = 0x5046_4649_4c49_4e47L;

    /**
     * The least time between two hand-overs of one organization on one replica. With several replicas they can come closer
     * together; the hourly limit is the bound over all replicas.
     */
    static final Duration SPACING = Duration.ofSeconds(10);

    static final int HOURLY_LIMIT = 30;
    static final int PUBLIC_PER_ACCOUNT_DAILY = 5;
    /** Attempts of one hand-over before the report stops and waits in Needs action. */
    static final int MAX_ATTEMPTS = 5;

    static final int MOVE_BATCH = 500;

    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackRepository feedback;
    private final DestinationSettings destinations;
    private final ProductFeedbackIssues issues;
    private final RoutingService routing;
    private final ProductFeedbackConsentRepository consents;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final ProductFeedbackMeters meters;
    private final AuditLog audit;
    private final FileIssueQueue fileIssues;
    private final Clock clock;

    private final PerOrganization<Instant> lastWrite = new PerOrganization<>(() -> Instant.EPOCH);

    FilingService(
            ProductFeedbackFilingRepository filings,
            ProductFeedbackRepository feedback,
            DestinationSettings destinations,
            ProductFeedbackIssues issues,
            RoutingService routing,
            ProductFeedbackConsentRepository consents,
            ApplicationEventPublisher events,
            TransactionTemplate transactions,
            ProductFeedbackMeters meters,
            AuditLog audit,
            FileIssueQueue fileIssues,
            Clock clock) {
        this.filings = filings;
        this.feedback = feedback;
        this.destinations = destinations;
        this.issues = issues;
        this.routing = routing;
        this.consents = consents;
        this.events = events;
        this.transactions = transactions;
        this.meters = meters;
        this.audit = audit;
        this.fileIssues = fileIssues;
        this.clock = clock;
    }

    @Autowired
    void registerWaiting(StoredGauges gauges) {
        gauges.oldest(ProductFeedbackMetrics.OLDEST_WAITING, this::oldestWaitingSeconds)
                .gauge(
                        ProductFeedbackMetrics.OLDEST_WAITING,
                        "Seconds that the oldest report not yet on GitHub or saved for the admins has waited",
                        Tags.empty(),
                        Long::doubleValue);
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT20S")
    void fileDue() {
        if (Duration.between(lastWrite.current(), clock.instant()).compareTo(SPACING) < 0) return;
        try {
            Lookup intent = transactions.execute(status -> claim());
            if (intent == null) return;
            var frozen = intent.frozen();
            // A repository that moved to another owner keeps its ID but gets another installation.
            var repository = frozen != null && frozen.fullName().equalsIgnoreCase(intent.target())
                    ? frozen
                    : reach(intent).orElse(null);
            if (Boolean.TRUE.equals(transactions.execute(status -> complete(intent, repository))))
                lastWrite.set(clock.instant());
        } catch (RuntimeException failed) {
            meters.failed(failed);
            log.warn(
                    "Product feedback filing claim failed: error={}",
                    failed.getClass().getSimpleName());
        }
    }

    private long oldestWaitingSeconds() {
        Instant now = clock.instant();
        // Silent Mode holds a routed report on purpose, so its wait is no sign of a stuck filing.
        return filings.oldestWaiting(!fileIssues.heldBySilentMode())
                .map(filing ->
                        Math.max(0, Duration.between(filing.getCreatedAt(), now).toSeconds()))
                .orElse(0L);
    }

    private record Lookup(
            UUID id,
            int generation,
            FilingState state,
            boolean publicRoute,
            String target,
            Instant destinationUpdatedAt,
            ProductFeedbackIssues.@Nullable Repository frozen) {}

    private Optional<ProductFeedbackIssues.Repository> reach(Lookup intent) {
        return intent.publicRoute()
                ? issues.repository(intent.target())
                : destinations.current().reachPrivateRepository(issues);
    }

    /** Claims a repository lookup; the hand-over checks its generation after the lookup returns. */
    private @Nullable Lookup claim() {
        Instant now = clock.instant();
        if (!filings.tryPaceLock(PACE_LOCK)) return null;
        // Both are about GitHub: a report bound for the admins must not wait behind them, or they cannot see it.
        boolean gitHubWaits = fileIssues.heldBySilentMode()
                || filings.countFiledSince(now.minus(Duration.ofHours(1))) >= HOURLY_LIMIT;
        UUID id = (gitHubWaits ? filings.claimableForAdmins(now) : filings.claimableFiling(now)).orElse(null);
        if (id == null) return null;
        ProductFeedbackFiling filing = filings.lock(id).orElseThrow();
        ProductFeedback report = feedback.findById(id).orElseThrow();
        ProductFeedbackDestination destination = destinations.current();
        String target = target(filing, report, destination, now);
        if (target == null) return null;
        filing.setAttempt(filing.getAttempt() + 1);
        filing.setNextAttemptAt(now.plus(ProductFeedbackFiling.LOOKUP_LEASE));
        filing.setUpdatedAt(now);
        return new Lookup(
                id,
                filing.getAttempt(),
                filing.getState(),
                filing.publicRoute(),
                target,
                destination.getUpdatedAt(),
                filing.recipient());
    }

    private static boolean owns(ProductFeedbackFiling filing, Lookup intent) {
        return filing.getAttempt() == intent.generation() && filing.getState() == intent.state();
    }

    private boolean complete(Lookup intent, ProductFeedbackIssues.@Nullable Repository repository) {
        if (!filings.tryPaceLock(PACE_LOCK)) return false;
        var filing = filings.lock(intent.id()).filter(row -> owns(row, intent)).orElse(null);
        if (filing == null) return false;
        Instant now = clock.instant();
        filing.setNextAttemptAt(now);
        var report = feedback.findById(intent.id()).orElse(null);
        if (report == null) return false;
        var destination = destinations.current();
        String target = target(filing, report, destination, now);
        if (target == null
                || !target.equalsIgnoreCase(intent.target())
                || !destination.getUpdatedAt().equals(intent.destinationUpdatedAt())
                || filings.countFiledSince(now.minus(Duration.ofHours(1))) >= HOURLY_LIMIT) return false;
        if (repository == null || (!filing.publicRoute() && !repository.isPrivate())) {
            stop(filing, report, FilingReason.DESTINATION_UNAVAILABLE, now);
            return false;
        }
        filing.setRepository(repository.fullName());
        filing.setRepositoryId(repository.id());
        filing.setRepositoryNodeId(repository.nodeId());
        filing.setInstallationId(repository.installationId());
        Draft draft = Objects.requireNonNull(routing.read(filing.getDraft()));
        // This row is not on GitHub, so a mention withdrawn since it was stored goes now.
        if (mentionWithdrawn(filing, report)) filing.setMentionLogin(null);
        var rendered = IssueRenderer.render(
                draft,
                new IssueRenderer.Context(
                        report.getAppVersion(), filing.getPageRoute(), null, filing.getDraftedAt() != null),
                destination.getPublicRepository(),
                filing.publicRoute()
                        ? null
                        : Objects.requireNonNull(filing.getReason()).words(),
                filing.publicRoute() ? null : intent.id().toString(),
                filing.publicRoute() ? filing.getMentionLogin() : null,
                intent.id().toString(),
                routing.version());
        filing.setIssueTitle(rendered.title());
        filing.setIssueText(rendered.shown());
        filing.setPayloadHash(CanonicalDigest.sha256Hex(rendered.title() + "\n" + rendered.body()));
        if (filing.getFirstAttemptAt() == null) filing.setFirstAttemptAt(now.minusSeconds(60));
        filing.apply(FilingLifecycle.Event.FILING_CLAIMED);
        handOver(
                filing,
                report,
                new FileIssueAdapter.IssueText(
                        rendered.title(), rendered.body(), draft.type() == Draft.Type.BUG ? "Bug" : "Feature"),
                now);
        return true;
    }

    private RoutingGate.Decision publicDecision(ProductFeedbackFiling filing, ProductFeedbackDestination destination) {
        // A private fallback also has text in draft. Only a validated model answer has a draft time.
        var draft = filing.getDraftedAt() == null ? null : routing.read(filing.getDraft());
        return RoutingGate.decide(new RoutingGate.Inputs(
                routing.consentCurrent(filing, destination),
                destination.getPublicRepository() != null,
                destination.getPrivateRepository() != null,
                draft,
                false,
                filing.isRiskLatch()));
    }

    private @Nullable String target(
            ProductFeedbackFiling filing, ProductFeedback report, ProductFeedbackDestination destination, Instant now) {
        if (destination.isPaused() || !destination.configured() || filing.getRoute() == FilingRoute.ADMINS) {
            keepForAdmins(filing, report, filing.getRoute() == FilingRoute.ADMINS ? filing.getReason() : null, now);
            return null;
        }
        boolean isPublic = filing.publicRoute();
        String target = isPublic ? destination.getPublicRepository() : destination.getPrivateRepository();
        if (target == null || routedElsewhere(filing, isPublic, destination, target)) {
            keepForAdmins(filing, report, FilingReason.DESTINATION_CHANGED, now);
            return null;
        }
        if (isPublic) {
            var decision = publicDecision(filing, destination);
            if (decision.route() != FilingRoute.PUBLIC) {
                if (decision.latch()) filing.setRiskLatch(true);
                reroutePrivate(filing, report, destination, decision.reason(), now);
                return null;
            }
            if (filings.countPublicFiledByAccountSince(report.getAccountId(), now.truncatedTo(ChronoUnit.DAYS))
                    >= PUBLIC_PER_ACCOUNT_DAILY) {
                reroutePrivate(filing, report, destination, FilingReason.OPTED_OUT, now);
                return null;
            }
        }
        return target;
    }

    /** Whether the report was routed to another repository than the destination names now. The ID decides if both have it. */
    private static boolean routedElsewhere(
            ProductFeedbackFiling filing, boolean isPublic, ProductFeedbackDestination destination, String target) {
        if (filing.getRepository() == null) return false;
        Long routed = filing.getRepositoryId();
        Long saved = isPublic ? null : destination.getPrivateRepositoryNativeId();
        if (routed != null && saved != null) return !routed.equals(saved);
        return !target.equalsIgnoreCase(filing.getRepository());
    }

    /**
     * Hands the report to the action of its first issue. Without {@code issue} the action only looks for the issue of an
     * earlier hand-over by its marker.
     */
    private void handOver(
            ProductFeedbackFiling filing,
            ProductFeedback report,
            FileIssueAdapter.@Nullable IssueText issue,
            Instant now) {
        filing.setUpdatedAt(now);
        fileIssues.enqueue(
                new FileIssueAdapter.File(
                        filing.getFeedbackId(),
                        filing.getAttempt(),
                        Objects.requireNonNull(filing.recipient()),
                        Objects.requireNonNull(filing.getFirstAttemptAt()),
                        issue),
                report.getAccountId(),
                Objects.requireNonNull(report.getCreatedAt()));
    }

    /**
     * Whether this hand-over of the report may create its issue now. An erasure, a purge or a newer hand-over can have
     * taken the report since the hand-over. The reporter can have kept it private, or turned off the mention that the
     * issue would carry. The report stays locked until the caller's transaction commits, and a change of the choice
     * takes the same lock.
     */
    boolean mayFile(UUID feedbackId, int generation) {
        return filings.lock(feedbackId)
                .filter(row -> row.getState() == FilingState.HANDED_OVER
                        && row.getIssueOpen() == null
                        && row.getAttempt() == generation)
                .filter(row -> !row.publicRoute()
                        || (publicDecision(row, destinations.current()).route() == FilingRoute.PUBLIC
                                && !mentionWithdrawn(
                                        row, feedback.findById(feedbackId).orElseThrow())))
                .isPresent();
    }

    /** Locks the report's filing, before the outbox locks its action to end it. */
    void hold(UUID feedbackId) {
        filings.lock(feedbackId);
    }

    private boolean mentionWithdrawn(ProductFeedbackFiling filing, ProductFeedback report) {
        return filing.publicRoute()
                && filing.getMentionLogin() != null
                // Any later event, not the newest: turning it on again does not reach a report already sent.
                && consents.existsByAccountIdAndMentionFalseAndCreatedAtAfter(
                        report.getAccountId(), filing.getCreatedAt());
    }

    /**
     * Records how the action of the report's first issue ended, in the transaction that ended it.
     *
     * @param issue where the issue is, when the action is done
     * @return false when the report is not filing, so the action ended something else
     */
    boolean ended(UUID feedbackId, ActionEnded ended, @Nullable IssuePlace issue) {
        ProductFeedbackFiling filing = filings.lock(feedbackId)
                .filter(row -> row.getState() == FilingState.HANDED_OVER && row.getIssueOpen() == null)
                .orElse(null);
        if (filing == null) return false;
        Instant now = clock.instant();
        ProductFeedback report = feedback.findById(feedbackId).orElseThrow();
        if (ended.state() == ActionState.DONE && issue != null) {
            // A restore check found the issue moved private: the filing records it there, as a move does.
            if (filing.publicRoute() && !issue.publicIssue()) filing.keepPrivateAt(issue);
            filed(filing, report, issue, now);
        } else if (ended.reason() == ActionStopReason.ABSENT || ended.reason() == ActionStopReason.WITHDRAWN) {
            // An admin's retry found no issue of an earlier generation, or the reporter's choice changed before the
            // create. The report takes the ordinary path again, from routing.
            filing.apply(FilingLifecycle.Event.FILING_REQUEUED);
            filing.setNextAttemptAt(now);
            filing.setUpdatedAt(now);
        } else {
            meters.step("file", ended.reason().name().toLowerCase(Locale.ROOT));
            stop(
                    filing,
                    report,
                    ended.reason() == ActionStopReason.REJECTED
                            ? FilingReason.GITHUB_REFUSED
                            : FilingReason.DESTINATION_UNAVAILABLE,
                    now);
        }
        return true;
    }

    /**
     * Takes a filed public report to the private repository that now has its issue, in the transaction of the move. A
     * {@code /publish} that still waits ends here, so that it does not make the report public again.
     */
    void madePrivate(UUID feedbackId, IssuePlace moved) {
        ProductFeedbackFiling filing = filings.lock(feedbackId)
                .filter(row -> row.getState() == FilingState.HANDED_OVER && row.publicRoute())
                .orElse(null);
        if (filing == null) return;
        Instant now = clock.instant();
        filing.keepPrivateAt(moved);
        filing.endPublishRequest();
        filing.setUpdatedAt(now);
        feedback.findById(feedbackId)
                .ifPresent(report -> events.publishEvent(new ProductFeedbackUpdatedEvent(
                        feedbackId,
                        report.getAccountId(),
                        ProductFeedbackUpdatedEvent.Kind.MADE_PRIVATE,
                        null,
                        false,
                        now)));
    }

    private void filed(ProductFeedbackFiling filing, ProductFeedback report, IssuePlace issue, Instant now) {
        filing.setIssueOpen(true);
        filing.setUpdatedAt(now);
        meters.step("file", "ok");
        Draft draft = routing.read(filing.getDraft());
        if (filing.publicRoute() && draft != null)
            destinations.recordPublicIssue(Objects.requireNonNull(issue.number()), IssueRenderer.title(draft.title()));
        events.publishEvent(new ProductFeedbackUpdatedEvent(
                filing.getFeedbackId(),
                report.getAccountId(),
                ProductFeedbackUpdatedEvent.Kind.FILED,
                filing.publicRoute() ? issue.url() : null,
                filing.publicRoute(),
                now));
    }

    private void reroutePrivate(
            ProductFeedbackFiling filing,
            ProductFeedback report,
            ProductFeedbackDestination destination,
            FilingReason reason,
            Instant now) {
        if (reason == FilingReason.OPTED_OUT) filing.setAllowPublic(false);
        if (destination.getPrivateRepository() == null) {
            keepForAdmins(filing, report, reason, now);
            return;
        }
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setReason(reason);
        filing.apply(FilingLifecycle.Event.REROUTED_PRIVATE);
        filing.setFiledAfter(null);
        filing.setRepository(null);
        filing.setRepositoryId(null);
        filing.setRepositoryNodeId(null);
        filing.setInstallationId(null);
        filing.setUpdatedAt(now);
        meters.route(FilingRoute.PRIVATE, reason);
    }

    /** The report stays saved for the admins, and the admin email announces it if the instance can send one. */
    void keepForAdmins(
            ProductFeedbackFiling filing, ProductFeedback report, @Nullable FilingReason reason, Instant now) {
        filing.apply(FilingLifecycle.Event.SAVED);
        filing.setRoute(FilingRoute.ADMINS);
        if (reason != null) filing.setReason(reason);
        filing.setUpdatedAt(now);
        notifyAdmins(report);
    }

    private void stop(ProductFeedbackFiling filing, ProductFeedback report, FilingReason reason, Instant now) {
        filing.apply(FilingLifecycle.Event.STOPPED);
        filing.setReason(reason);
        filing.setUpdatedAt(now);
        meters.step("file", "stopped");
        log.warn("Product feedback filing stopped: feedbackId={}, reason={}", filing.getFeedbackId(), reason.tag());
        notifyAdmins(report);
    }

    private void notifyAdmins(ProductFeedback report) {
        events.publishEvent(new ProductFeedbackSubmittedEvent(
                report.getId(),
                Objects.requireNonNull(report.getCreatedAt()),
                switch (report.getKind()) {
                    case BUG -> ProductFeedbackSubmittedEvent.Kind.BUG;
                    case IDEA -> ProductFeedbackSubmittedEvent.Kind.IDEA;
                    case FEEDBACK -> ProductFeedbackSubmittedEvent.Kind.FEEDBACK;
                }));
    }

    /**
     * Sends a report that is saved for the admins to GitHub, as a private issue. An admin's action never publishes: a
     * public issue needs the reporter's own choice. A report whose author was told about the model starts over from
     * drafting, from their latest text. An older one skips the model: it routes without a draft, so its issue is the
     * author's redacted text. Each call changes one row under its lock, so a repeated or interrupted move changes
     * nothing twice, and the marker keeps a write from making a second issue.
     *
     * @return false when this report is resolved, not saved for the admins, or no repository can take it now
     */
    boolean fileSaved(UUID feedbackId, long accountId) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            ProductFeedbackDestination destination = destinations.current();
            ProductFeedbackFiling filing = filings.lock(feedbackId)
                    .filter(row -> row.canFileAt(destination))
                    .orElse(null);
            if (filing == null) return false;
            ProductFeedback report = feedback.findById(feedbackId).orElseThrow();
            if (report.isResolved()) return false;
            if (!audit.adminAction(new AdminAction.FeedbackFiled(accountId, feedbackId)))
                throw new IllegalStateException("The filing could not be audited");
            meters.step("file_saved", "ok");
            Instant now = clock.instant();
            boolean drafted = filing.isFileDisclosed();
            // A held report the reporter edited keeps its edit here; a report saved at submission has none yet.
            if (drafted && filing.getPromptInput() == null) routing.prepare(filing, report, report.getMessage());
            filing.setAllowPublic(false);
            filing.setMentionLogin(null);
            filing.clearRecipient();
            filing.setDraft(null);
            filing.setRoute(null);
            filing.setReason(null);
            filing.setFiledAfter(null);
            // The wait that the stuck alert measures starts here, not when the report was saved.
            filing.setCreatedAt(now);
            filing.setAnswer(null);
            filing.apply(drafted ? FilingLifecycle.Event.MOVED_DRAFTED : FilingLifecycle.Event.MOVED_UNDRAFTED);
            filing.setNextAttemptAt(now);
            filing.setUpdatedAt(now);
            if (drafted) fileIssues.draft(filing, report, now);
            return true;
        }));
    }

    /** Files each listed report that is still saved. A repeated call files only what is left. */
    int fileAllSaved(List<UUID> reportIds, long accountId) {
        int moved = 0;
        for (UUID id : new LinkedHashSet<>(reportIds)) {
            if (fileSaved(id, accountId)) moved++;
        }
        return moved;
    }

    /** Sends a stopped report through the pipeline again, from routing. */
    boolean retry(UUID feedbackId) {
        ProductFeedbackIssues.Repository present = presentRecipient(feedbackId).orElse(null);
        return Boolean.TRUE.equals(transactions.execute(status -> filings.lock(feedbackId)
                .filter(filing -> filing.getState() == FilingState.STOPPED)
                .map(filing -> {
                    Instant now = clock.instant();
                    filing.setNextAttemptAt(now);
                    filing.setUpdatedAt(now);
                    ProductFeedbackIssues.Repository frozen = filing.recipient();
                    if (filing.getFirstAttemptAt() != null && frozen != null) {
                        if (present != null && present.id() == frozen.id()) {
                            filing.setRepositoryNodeId(present.nodeId());
                            filing.setRepository(present.fullName());
                            filing.setInstallationId(present.installationId());
                        }
                        // A write may have reached GitHub: look for it by its marker before anything writes again.
                        filing.apply(FilingLifecycle.Event.RETRIED_RECONCILE);
                        filing.setAttempt(filing.getAttempt() + 1);
                        handOver(filing, feedback.findById(feedbackId).orElseThrow(), null, now);
                    } else if (filing.getDraft() == null) {
                        filing.apply(FilingLifecycle.Event.RETRIED_DRAFT);
                        fileIssues.draft(filing, feedback.findById(feedbackId).orElseThrow(), now);
                    } else {
                        filing.setRepository(null);
                        filing.setRepositoryId(null);
                        filing.setRepositoryNodeId(null);
                        filing.setInstallationId(null);
                        filing.apply(FilingLifecycle.Event.RETRIED_ROUTE);
                        filing.setAnswer(null);
                    }
                    return true;
                })
                .orElse(false)));
    }

    /**
     * The saved private repository, as GitHub reports it now, for the retry of a tried private report. If the report went
     * to it before it moved to another owner, it now has another installation, and the old one can no longer find the
     * issue. The caller compares the IDs. Empty when GitHub does not answer: the search then goes on with what is
     * stored.
     */
    private Optional<ProductFeedbackIssues.Repository> presentRecipient(UUID feedbackId) {
        boolean tried = filings.findById(feedbackId)
                .filter(filing -> filing.getState() == FilingState.STOPPED && !filing.publicRoute())
                .filter(filing -> filing.getFirstAttemptAt() != null)
                .isPresent();
        if (!tried) return Optional.empty();
        try {
            return destinations.current().reachPrivateRepository(issues);
        } catch (RuntimeException failed) {
            log.warn(
                    "Could not read the private repository before a retry: errorType={}",
                    failed.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** The newest stopped reports with what an admin needs to retry them, in two reads. */
    List<FilingDTOs.ProductFeedbackNeedsActionDTO> needsAction() {
        List<ProductFeedbackFiling> stopped =
                filings.findAllByStateOrderByUpdatedAtDesc(FilingState.STOPPED, PageRequest.of(0, 100));
        Map<UUID, ProductFeedback> reports = new HashMap<>();
        feedback.findAllById(stopped.stream()
                        .map(ProductFeedbackFiling::getFeedbackId)
                        .toList())
                .forEach(report -> reports.put(report.getId(), report));
        List<FilingDTOs.ProductFeedbackNeedsActionDTO> items = new ArrayList<>();
        for (ProductFeedbackFiling filing : stopped) {
            ProductFeedback report = reports.get(filing.getFeedbackId());
            if (report == null) continue;
            items.add(new FilingDTOs.ProductFeedbackNeedsActionDTO(
                    report.getId(),
                    report.getKind(),
                    Objects.requireNonNull(report.getCreatedAt()),
                    filing.getUpdatedAt(),
                    filing.getReason() == null ? "unknown" : filing.getReason().words(),
                    filing.getRoute() == null
                            ? FilingDTOs.ReportRoute.PRIVATE
                            : FilingDTOs.ReportRoute.valueOf(filing.getRoute().name()),
                    filing.getRepository()));
        }
        return items;
    }
}
