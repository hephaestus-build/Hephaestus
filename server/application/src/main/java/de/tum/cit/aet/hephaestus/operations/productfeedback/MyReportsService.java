package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.EditProductFeedbackDraftDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.MyProductFeedbackDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackSharingDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ReportRoute;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ReportState;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ReportVisibility;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackSharingDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** What a person does with their own reports and their sharing choice. */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("A person's own product feedback reports, from every workspace they sent one from")
class MyReportsService {

    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackRepository feedback;
    private final SharingChoices choices;
    private final DestinationSettings destinations;
    private final RoutingService routing;
    private final FileIssueQueue fileIssues;
    private final GitHubLogins logins;
    private final IssueTransfers transfers;
    private final ReportIssues reports;
    private final TransactionTemplate transactions;
    private final ProductFeedbackMeters meters;
    private final Clock clock;

    MyReportsService(
            ProductFeedbackFilingRepository filings,
            ProductFeedbackRepository feedback,
            SharingChoices choices,
            DestinationSettings destinations,
            RoutingService routing,
            FileIssueQueue fileIssues,
            GitHubLogins logins,
            IssueTransfers transfers,
            ReportIssues reports,
            TransactionTemplate transactions,
            ProductFeedbackMeters meters,
            Clock clock) {
        this.filings = filings;
        this.feedback = feedback;
        this.choices = choices;
        this.destinations = destinations;
        this.routing = routing;
        this.fileIssues = fileIssues;
        this.logins = logins;
        this.transfers = transfers;
        this.reports = reports;
        this.transactions = transactions;
        this.meters = meters;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ProductFeedbackSharingDTO sharing(long accountId) {
        return sharingOf(accountId);
    }

    private ProductFeedbackSharingDTO sharingOf(long accountId) {
        ProductFeedbackDestination destination = destinations.current();
        ProductFeedbackConsent consent = choices.current(accountId);
        return new ProductFeedbackSharingDTO(
                destination.configured() && !destination.isPaused(),
                destination.isPaused() ? null : destination.getPublicRepository(),
                consent == null ? null : consent.isAllowPublic(),
                consent != null && consent.isMention(),
                logins.of(accountId).orElse(null),
                consent == null ? null : consent.getCreatedAt());
    }

    public ProductFeedbackSharingDTO updateSharing(long accountId, UpdateProductFeedbackSharingDTO request) {
        ProductFeedbackSharingDTO updated;
        do {
            updated = transactions.execute(status -> tryUpdateSharing(accountId, request));
        } while (updated == null);
        return updated;
    }

    /** Null, with nothing changed, when a report from one more workspace came meanwhile. */
    private @Nullable ProductFeedbackSharingDTO tryUpdateSharing(
            long accountId, UpdateProductFeedbackSharingDTO request) {
        boolean changesReports = !request.allowPublic() || !request.mention();
        if (changesReports && !choices.holdWithReports(accountId)) return null;
        Instant now = clock.instant();
        choices.change(accountId, request.allowPublic(), request.mention(), now);
        if (changesReports) {
            // Locked: a claim that takes a held row at this moment must not be overwritten by this flush.
            for (ProductFeedbackFiling filing : filings.lockAllByAccount(accountId)) {
                if (!request.mention() && !mayBeOnGitHub(filing)) filing.setMentionLogin(null);
                if (request.allowPublic() || !filing.isAllowPublic()) continue;
                if (!isOnGitHub(filing)) keepPrivate(filing, now);
                else if (filing.getRoute() == FilingRoute.PRIVATE) filing.setAllowPublic(false);
            }
        }
        return sharingOf(accountId);
    }

    /**
     * Opens a report's filing at submission. Returns the route it is heading for. Without a destination, or while
     * paused, the report stays saved for the admins.
     *
     * @param share the composer's box for this report; null keeps the remembered choice, and without one it is private
     */
    ProductFeedbackFiling open(ProductFeedback report, @Nullable Boolean share, Instant now) {
        ProductFeedbackDestination destination = destinations.current();
        if (!destination.configured() || destination.isPaused()) return filings.save(savedForAdmins(report, now));
        boolean publicDestination = destination.getPublicRepository() != null;
        ProductFeedbackConsent consent = choices.current(report.getAccountId());
        boolean allowPublic = publicDestination && (share != null ? share : consent != null && consent.isAllowPublic());
        // Only a tick is a choice, so it alone records one. Silence stays private and records nothing: Recital 32.
        if (allowPublic) consent = choices.ticked(report.getAccountId(), consent, destination, now);
        var filing = new ProductFeedbackFiling(report.getId(), FilingState.DRAFT_QUEUED, allowPublic, now);
        if (consent != null) filing.setConsentId(consent.getId());
        routing.prepare(filing, report, report.getMessage());
        if (allowPublic) {
            filing.setFiledAfter(now.plus(DraftingService.HOLD));
            if (consent != null && consent.isMention())
                filing.setMentionLogin(logins.of(report.getAccountId()).orElse(null));
        }
        ProductFeedbackFiling saved = filings.save(filing);
        fileIssues.draft(saved, report, now);
        return saved;
    }

    private static ProductFeedbackFiling savedForAdmins(ProductFeedback report, Instant now) {
        var filing = new ProductFeedbackFiling(report.getId(), FilingState.SAVED, false, now);
        filing.setRoute(FilingRoute.ADMINS);
        return filing;
    }

    @Transactional(readOnly = true)
    public List<MyProductFeedbackDTO> mine(long accountId, boolean instanceAdmin) {
        var byId = new HashMap<UUID, ProductFeedbackFiling>();
        filings.findAllByAccount(accountId).forEach(filing -> byId.put(filing.getFeedbackId(), filing));
        var current = reports.latest(byId.keySet());
        boolean silent = fileIssues.heldBySilentMode();
        return feedback.findAllByAccountIdOrderByCreatedAtDesc(accountId).stream()
                .map(report ->
                        dto(report, byId.get(report.getId()), current.get(report.getId()), instanceAdmin, silent))
                .sorted(Comparator.comparing(MyProductFeedbackDTO::createdAt).reversed())
                .toList();
    }

    @Transactional
    public MyProductFeedbackDTO keepPrivate(long accountId, UUID id) {
        ProductFeedback report = owned(accountId, id);
        ProductFeedbackFiling filing = filings.lock(id).orElseThrow(() -> conflict("This report has no filing."));
        if (filing.getState() == FilingState.HANDED_OVER)
            throw conflict("This report is already being filed. Use Make private once it is on GitHub.");
        keepPrivate(filing, clock.instant());
        return dto(report, filing);
    }

    private void keepPrivate(ProductFeedbackFiling filing, Instant now) {
        filing.setAllowPublic(false);
        filing.setFiledAfter(null);
        if (!mayBeOnGitHub(filing)) filing.setMentionLogin(null);
        if (filing.getState() == FilingState.HELD) {
            ProductFeedbackDestination destination = destinations.current();
            filing.setRoute(destination.getPrivateRepository() != null ? FilingRoute.PRIVATE : FilingRoute.ADMINS);
            filing.setReason(FilingReason.OPTED_OUT);
            // Routing froze the public repository. Left in place, filing would read it as a changed destination.
            filing.clearRecipient();
            filing.apply(FilingLifecycle.Event.KEPT_PRIVATE);
            filing.setNextAttemptAt(now);
            meters.route(Objects.requireNonNull(filing.getRoute()), FilingReason.OPTED_OUT);
        }
        filing.setUpdatedAt(now);
    }

    /**
     * Edits a held report. The model drafts the edited text again, redaction and the gate run on the new revision, the
     * risk latch stays, and the hold starts over.
     */
    @Transactional
    public MyProductFeedbackDTO edit(long accountId, UUID id, EditProductFeedbackDraftDTO request) {
        ProductFeedback report = owned(accountId, id);
        ProductFeedbackFiling filing = filings.lock(id).orElseThrow(() -> conflict("This report has no filing."));
        if (filing.getState() != FilingState.HELD) throw conflict("This report can no longer be edited.");
        Instant now = clock.instant();
        routing.prepare(
                filing,
                report,
                request.title().strip() + "\n\n" + request.description().strip());
        filing.apply(FilingLifecycle.Event.EDITED);
        filing.setFiledAfter(now.plus(DraftingService.HOLD));
        filing.setNextAttemptAt(now);
        filing.setUpdatedAt(now);
        fileIssues.draft(filing, report, now);
        return dto(report, filing);
    }

    /** Lets a private report be promoted with {@code /publish}, or takes that back while it is private. */
    @Transactional
    public MyProductFeedbackDTO allowPublic(long accountId, UUID id, boolean allow) {
        ProductFeedback report = owned(accountId, id);
        ProductFeedbackFiling filing = filings.lock(id).orElseThrow(() -> conflict("This report has no filing."));
        if (filing.getRoute() != FilingRoute.PRIVATE) throw conflict("Only a private report can change this.");
        Instant now = clock.instant();
        if (allow) {
            var latest = reports.latest(List.of(id)).get(id);
            if (latest != null && latest.unconfirmed(filing))
                throw conflict("Wait until GitHub confirms who can read the issue.");
            ProductFeedbackDestination destination = destinations.current();
            if (destination.getPublicRepository() == null)
                throw conflict("This instance has no public repository for this report.");
            // Promotion reads the consent on the filing, and a report sent unticked has none.
            filing.setConsentId(choices.ticked(accountId, choices.current(accountId), destination, now)
                    .getId());
        }
        filing.setAllowPublic(allow);
        filing.setUpdatedAt(now);
        return dto(report, filing);
    }

    /** Moves the person's own public issue to the private repository. Copies made while it was public can remain. */
    public MyProductFeedbackDTO makePrivate(long accountId, UUID id) {
        var issue = Objects.requireNonNull(transactions.execute(status -> {
            var found = movable(accountId, id);
            if (destinations.current().getPrivateRepository() == null)
                throw conflict("This instance has no private repository to move it to.");
            return found;
        }));
        var to = transfers.target(issue.place());
        UUID move = Objects.requireNonNull(transactions.execute(status -> queueMove(accountId, id, to)))
                .orElseThrow(
                        () -> conflict("Another change of this report is on its way to GitHub. Try again shortly."));
        // The move's end takes the filing to the private repository (FilingService.madePrivate).
        switch (transfers.run(move).orElse(null)) {
            case ActionResult.Done done -> meters.step("transfer", "ok");
            case ActionResult.Failed failed -> throw conflict("GitHub refused to move the issue.");
            case ActionResult.NotWritten held
            when fileIssues.heldBySilentMode() ->
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Silent mode is on, so nothing goes to GitHub. Hephaestus moves the issue when an admin turns silent mode off.");
            // Another write about the report may still run, or the outbox takes the move first.
            case null ->
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "GitHub has not confirmed the move yet. Hephaestus will check again.");
            default ->
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "GitHub did not confirm the move. Hephaestus tries again.");
        }
        return Objects.requireNonNull(transactions.execute(
                status -> dto(owned(accountId, id), filings.findById(id).orElseThrow())));
    }

    /**
     * Queues the move, or gives it to the publication that still has to comment on the old private issue and close it.
     * The reporter's choice comes first, so that rest is left out and the {@code /publish} ends here.
     */
    private Optional<UUID> queueMove(long accountId, UUID id, ProductFeedbackIssues.Repository to) {
        var issue = movable(accountId, id);
        // A read for the moved issue starts here. GitHub filters by the last update, and a move updates the issue. An
        // earlier move that GitHub did not confirm can have updated it at any time since the issue exists.
        Instant since = issue.action().state() == ActionState.DONE
                ? clock.instant().minus(Duration.ofHours(1))
                : issue.place().since();
        var move = new FileIssueAdapter.Move(id, to, since);
        if (issue.filing().getPublishRequestedBy() != null && reports.replace(issue.action(), move)) {
            issue.filing().endPublishRequest();
            return Optional.of(issue.action().id());
        }
        return fileIssues.move(
                issue.action().key(),
                move,
                accountId,
                Objects.requireNonNull(owned(accountId, id).getCreatedAt()));
    }

    /** The person's own public issue, with the report's filing locked. */
    private PublicIssue movable(long accountId, UUID id) {
        // First, before the report's tables: a migration that holds one cannot keep the refusal waiting, and no
        // migration starts until this read commits.
        if (!filings.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
        owned(accountId, id);
        var filing = filings.lock(id).orElseThrow(() -> conflict("This report has no filing."));
        var action = reports.currentAction(id).orElse(null);
        if (filing.getState() != FilingState.HANDED_OVER || !filing.publicRoute() || action == null)
            throw conflict("Only a public issue can be made private.");
        return new PublicIssue(filing, action, Objects.requireNonNull(reports.place(action.place())));
    }

    private record PublicIssue(ProductFeedbackFiling filing, IssueAction action, IssuePlace place) {}

    private ProductFeedback owned(long accountId, UUID id) {
        return feedback.findById(id)
                .filter(report -> report.getAccountId() == accountId)
                .orElseThrow(() -> new EntityNotFoundException("Product feedback", id.toString()));
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static boolean isOnGitHub(ProductFeedbackFiling filing) {
        return filing.getState() == FilingState.HANDED_OVER && filing.getIssueOpen() != null;
    }

    /**
     * Whether GitHub may hold an issue written from this row. Its stored mention then stays, as the record of what that
     * issue names; before a new write, {@link FilingService} applies the person's choice again.
     */
    private static boolean mayBeOnGitHub(ProductFeedbackFiling filing) {
        return filing.getState() == FilingState.HANDED_OVER
                || (filing.getState() == FilingState.STOPPED && filing.getFirstAttemptAt() != null);
    }

    MyProductFeedbackDTO dto(ProductFeedback report, @Nullable ProductFeedbackFiling filing) {
        var current = reports.latest(List.of(report.getId())).get(report.getId());
        return dto(report, filing, current, false, fileIssues.heldBySilentMode());
    }

    /**
     * @param latest the last issue or possible publication of the report
     * @param instanceAdmin the reader administers the instance, so a private issue's address tells them nothing new
     * @param silent whether Silent Mode is on
     */
    MyProductFeedbackDTO dto(
            ProductFeedback report,
            @Nullable ProductFeedbackFiling filing,
            ReportIssues.@Nullable Latest latest,
            boolean instanceAdmin,
            boolean silent) {
        String message = report.getMessage().strip();
        if (filing == null)
            return new MyProductFeedbackDTO(
                    report.getId(),
                    report.getKind(),
                    message,
                    Objects.requireNonNull(report.getCreatedAt()),
                    ReportState.SAVED_FOR_ADMINS,
                    ReportRoute.ADMINS,
                    ReportVisibility.PRIVATE,
                    null,
                    null,
                    null,
                    null,
                    false,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    false,
                    false,
                    false,
                    false);
        ReportState state = FilingLifecycle.reporterState(filing.getState(), filing.getRoute());
        FilingRoute route = filing.getRoute();
        ReportRoute shown = route == null
                ? (filing.isAllowPublic() ? ReportRoute.PUBLIC : ReportRoute.PRIVATE)
                : ReportRoute.valueOf(route.name());
        IssuePlace issue = latest == null ? null : latest.place();
        ReportVisibility visibility;
        if (latest != null && latest.unconfirmed(filing)) {
            visibility = ReportVisibility.UNKNOWN;
            shown = ReportRoute.PUBLIC;
            state = latest.live() ? ReportState.FILING : ReportState.STOPPED;
        } else if (issue != null && issue.number() != null) {
            state = ReportState.FILED;
            shown = issue.publicIssue() ? ReportRoute.PUBLIC : ReportRoute.PRIVATE;
            visibility = issue.publicIssue() ? ReportVisibility.PUBLIC : ReportVisibility.PRIVATE;
        } else {
            visibility = shown == ReportRoute.PUBLIC ? ReportVisibility.CAN_BECOME_PUBLIC : ReportVisibility.PRIVATE;
        }
        boolean unconfirmed = visibility == ReportVisibility.UNKNOWN;
        Draft draft = routing.read(filing.getDraft());
        boolean filed = state == ReportState.FILED;
        boolean isPublicIssue = visibility == ReportVisibility.PUBLIC;
        IssuePlace shownIssue = isPublicIssue || instanceAdmin ? issue : null;
        FilingReason reason = filing.getReason();
        boolean held = filing.getState() == FilingState.HELD;
        Instant filedAfter = filing.getFiledAfter();
        boolean holdEnded = held && (filedAfter == null || !filedAfter.isAfter(clock.instant()));
        boolean drafting = state == ReportState.DRAFTING;
        return new MyProductFeedbackDTO(
                report.getId(),
                report.getKind(),
                message,
                Objects.requireNonNull(report.getCreatedAt()),
                state,
                shown,
                visibility,
                unconfirmed || reason == null || reason == FilingReason.NONE ? null : reason.words(),
                held || drafting ? filedAfter : null,
                drafting ? filing.getDraftingStartedAt() : null,
                drafting ? DraftingService.deadline(filing) : null,
                filing.getState() == FilingState.DRAFT_WAITING,
                silent && !unconfirmed && (state == ReportState.FILING || holdEnded),
                shownIssue == null ? null : shownIssue.url(),
                shownIssue == null ? null : shownIssue.number(),
                filed && Boolean.FALSE.equals(filing.getIssueOpen()) ? filing.getIssueStateReason() : null,
                filed ? filing.getIssueTitle() : null,
                filed ? filing.getIssueText() : null,
                filing.getRemoved(),
                draft == null || filing.getDraftedAt() == null ? null : draft.title(),
                draft == null || !held ? null : draft.type() == Draft.Type.BUG ? draft.observed() : draft.problem(),
                filing.isAllowPublic(),
                held
                        || (filing.isAllowPublic()
                                && (filing.getState() == FilingState.DRAFT_QUEUED
                                        || filing.getState() == FilingState.DRAFTING
                                        || filing.getState() == FilingState.DRAFT_WAITING
                                        || filing.getState() == FilingState.ANSWERED)),
                held && draft != null && filing.getDraftedAt() != null,
                (isPublicIssue
                                || (state == ReportState.STOPPED
                                        && issue != null
                                        && issue.publicIssue()
                                        && issue.number() != null))
                        && destinations.current().getPrivateRepository() != null,
                route == FilingRoute.PRIVATE
                        && (filing.isAllowPublic()
                                || (!unconfirmed
                                        && shown == ReportRoute.PRIVATE
                                        && !filing.isRiskLatch()
                                        && filing.getDraftedAt() != null
                                        && destinations.current().getPublicRepository() != null)));
    }
}
