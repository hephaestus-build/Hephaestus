package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Moves a reporter's public issue to the private repository ({@link ActionKind#TRANSFER_ISSUE}). The reporter's request
 * carries it out at once ({@link IssueTransfers}); after an unclear answer, the executor tries again. A done move takes
 * the filing with it, whichever of the two ends it.
 */
@Component
@ConditionalOnServerRole
class TransferIssueAdapter implements ActionAdapter {
    private static final Logger log = LoggerFactory.getLogger(TransferIssueAdapter.class);

    private static final int MAX_ATTEMPTS = 5;

    /**
     * One move of one issue.
     *
     * @param marker the marker the issue carries ({@link ProductFeedbackFiling#issueMarker}): the report's own, or the
     *     promotion marker of its publication. No other issue of the report carries it, so a lookup never finds the
     *     closed private issue or the moved copy of an earlier publication. A move asked before this release can carry
     *     the report's earlier promotion marker, which every publication of the report shared.
     * @param since a time before the issue's last update, so a lookup by its marker finds it
     * @param requestedAt when the reporter asked; each request is its own move
     */
    record Payload(
            UUID feedbackId,
            long accountId,
            String marker,
            Instant requestedAt,
            ProductFeedbackIssues.Repository to,
            long number,
            String nodeId,
            String url,
            Instant since) {}

    /** The moved issue and where it is now, as {@code readback_ref}: an ended action keeps no payload. */
    record Ref(long number, String nodeId, String url, ProductFeedbackIssues.Repository to) {}

    private final ProductFeedbackIssues issues;
    private final ProductFeedbackIssueUpdates updates;
    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackRepository feedback;
    private final ApplicationEventPublisher events;
    private final ObjectMapper mapper;
    private final Clock clock;

    TransferIssueAdapter(
            ProductFeedbackIssues issues,
            ProductFeedbackIssueUpdates updates,
            ProductFeedbackFilingRepository filings,
            ProductFeedbackRepository feedback,
            ApplicationEventPublisher events,
            ObjectMapper mapper,
            Clock clock) {
        this.issues = issues;
        this.updates = updates;
        this.filings = filings;
        this.feedback = feedback;
        this.events = events;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** The move of one issue node; the same issue never moves twice at once. */
    static ActionRequest request(ObjectMapper mapper, Payload payload) {
        return ActionRequest.keyedByIdempotency(
                ActionKind.TRANSFER_ISSUE,
                null,
                FileIssueAdapter.lane(payload.feedbackId()),
                "transfer_issue:" + payload.feedbackId() + ":" + payload.nodeId() + ":"
                        + payload.requestedAt().toEpochMilli(),
                mapper.valueToTree(payload),
                new ActionRequest.Options(
                        payload.accountId(), MAX_ATTEMPTS, null, null, RestoreScope.NotNeeded.INSTANCE));
    }

    @Override
    public ActionKind kind() {
        return ActionKind.TRANSFER_ISSUE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(Payload.class);
    }

    /** The reporter asked for the move to the private repository, and nothing takes that request back. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /** Product feedback belongs to the instance, not to a workspace. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        Payload payload = mapper.treeToValue(attempt.payload(), Payload.class);
        boolean fenced = false;
        try {
            // An earlier attempt or an earlier request may have moved it: the issue keeps its marker in the private
            // repository. A move of one issue cannot make a second one, so it is sent again when the read finds none.
            var moved = findMoved(payload);
            if (moved.isPresent()) return done(moved.get(), payload.to());
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            return done(
                    updates.transfer(
                            new ProductFeedbackIssues.Issue(payload.number(), payload.nodeId(), payload.url()),
                            payload.to()),
                    payload.to());
        } catch (ProductFeedbackIssues.Refused refused) {
            // After an unclear move, GitHub also refuses because the issue already left: the next attempt looks again.
            if (attempt.writeStarted()) return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
            return new ActionResult.Failed(ActionStopReason.REJECTED);
        } catch (ProductFeedbackIssues.Held held) {
            return new ActionResult.NotWritten(FileIssueAdapter.HELD_WAIT);
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends. Before a write that spends no attempt.
            if (!fenced) throw limited;
            return new ActionResult.NotWritten(ActionExecutor.waitAfter(limited, attempt.attempt()));
        } catch (RuntimeException unclear) {
            return fenced || attempt.writeStarted()
                    ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                    : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        }
    }

    private ActionResult done(ProductFeedbackIssues.Issue issue, ProductFeedbackIssues.Repository to) {
        return new ActionResult.Done(ref(issue, to));
    }

    private String ref(ProductFeedbackIssues.Issue issue, ProductFeedbackIssues.Repository to) {
        return mapper.writeValueAsString(new Ref(issue.number(), issue.nodeId(), issue.url(), to));
    }

    /**
     * Reads back a move that a restore left live: the issue keeps its marker in the private repository. When the read
     * finds none, the attempt after the lift sends the move, also after a possible write. A move asked before this
     * release is not read back, so nothing proves it either way.
     */
    @Override
    public CheckResult check(ActionCheck check) {
        Payload payload = mapper.treeToValue(check.payload(), Payload.class);
        if (askedBeforeThisRelease(payload))
            return new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());
        return findMoved(payload)
                .<CheckResult>map(moved -> new CheckResult.Found(ref(moved, payload.to())))
                .orElseGet(CheckResult.Absent::new);
    }

    /**
     * The issue that the move put in the target. A move asked before this release carries the report's earlier
     * promotion marker, which a copy that the reporter made private of an earlier publication also carries. So it is not
     * read, and nothing shows whether it went through.
     */
    private Optional<ProductFeedbackIssues.Issue> findMoved(Payload payload) {
        if (askedBeforeThisRelease(payload)) return Optional.empty();
        return issues.findByMarker(payload.to(), payload.marker(), payload.since());
    }

    private static boolean askedBeforeThisRelease(Payload payload) {
        return payload.marker()
                .equals(IssueRenderer.earlierPromotionMarker(payload.feedbackId())
                        .toString());
    }

    @Override
    public void holdOwner(ActionRef action) {
        filings.lock(reportOf(action.idempotencyKey()));
    }

    /**
     * A done move takes the filing to the private repository, in the transaction that ended the action. An open {@code
     * /publish} ends with it: it was given for the issue that this one replaced.
     */
    @Override
    public void ended(ActionEnded ended) {
        String ref = ended.readbackRef();
        if (ended.state() != ActionState.DONE || ref == null) return;
        Ref moved = mapper.readValue(ref, Ref.class);
        UUID id = reportOf(ended.idempotencyKey());
        String rest = rest(ended.idempotencyKey());
        String fromNode = rest.substring(rest.indexOf(':') + 1, rest.lastIndexOf(':'));
        var current = filings.lock(id)
                .filter(filing -> filing.getState() == FilingState.FILED
                        && filing.getRoute() == FilingRoute.PUBLIC
                        && fromNode.equals(filing.getIssueNodeId()));
        if (current.isEmpty())
            log.info("Product feedback move ended, but its filing changed meanwhile: feedbackId={}", id);
        current.ifPresent(filing -> {
            Instant now = clock.instant();
            filing.apply(FilingLifecycle.Event.ROUTE_CHANGED_ON_GITHUB);
            filing.setRoute(FilingRoute.PRIVATE);
            filing.setReason(FilingReason.OPTED_OUT);
            filing.setAllowPublic(false);
            filing.setRepository(moved.to().fullName());
            filing.setRepositoryId(moved.to().id());
            filing.setRepositoryNodeId(moved.to().nodeId());
            filing.setInstallationId(moved.to().installationId());
            filing.setIssueNumber(moved.number());
            filing.setIssueNodeId(moved.nodeId());
            filing.setIssueUrl(moved.url());
            filing.endPublishRequest();
            filing.setUpdatedAt(now);
            feedback.findById(id)
                    .ifPresent(report -> events.publishEvent(new ProductFeedbackUpdatedEvent(
                            id,
                            report.getAccountId(),
                            ProductFeedbackUpdatedEvent.Kind.MADE_PRIVATE,
                            null,
                            false,
                            now)));
        });
    }

    private static UUID reportOf(String key) {
        String rest = rest(key);
        return UUID.fromString(rest.substring(0, rest.indexOf(':')));
    }

    /** The key is transfer_issue:<report>:<issue node>:<requested at>. */
    private static String rest(String key) {
        return key.substring("transfer_issue:".length());
    }
}
