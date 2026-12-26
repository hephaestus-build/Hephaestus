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
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Files one product-feedback issue on GitHub ({@link ActionKind#FILE_ISSUE}). Each issue body carries the report's id
 * as its marker, so an attempt after one that may have reached GitHub looks for that issue. While it finds none, it
 * writes nothing: a complete read can still miss an issue that GitHub just created. So a report does not become two
 * issues, and one whose issue does not show up waits for an admin.
 */
@Component
@ConditionalOnServerRole
class FileIssueAdapter implements ActionAdapter {

    private static final String KEY_PREFIX = "file_issue:";

    /** How long a GitHub write waits before it asks again whether Silent Mode still holds it. */
    static final Duration HELD_WAIT = Duration.ofMinutes(5);

    /**
     * One hand-over of a report.
     *
     * @param generation the report's hand-over; an end of an older one changes nothing
     * @param since the earliest time an issue of this report can have been created
     * @param issue what to file; {@code null} only looks for an earlier generation's issue
     */
    record Payload(
            UUID feedbackId,
            int generation,
            ProductFeedbackIssues.Repository repository,
            Instant since,
            @Nullable IssueText issue) {}

    record IssueText(String title, String body, @Nullable String type) {}

    /**
     * The issue as {@code readback_ref}.
     *
     * @param movedTo the private repository that the issue moved to before a restore check found it; null when it is in
     *     the repository it was filed in
     */
    record Ref(long number, String nodeId, String url, ProductFeedbackIssues.@Nullable Repository movedTo) {}

    private final ProductFeedbackIssues issues;
    private final FilingService filing;
    private final DestinationSettings destinations;
    private final ObjectMapper mapper;

    FileIssueAdapter(
            ProductFeedbackIssues issues, FilingService filing, DestinationSettings destinations, ObjectMapper mapper) {
        this.issues = issues;
        this.filing = filing;
        this.destinations = destinations;
        this.mapper = mapper;
    }

    /** The lane of every GitHub write about one report. */
    static String lane(UUID feedbackId) {
        return KEY_PREFIX + feedbackId;
    }

    /** The action of one hand-over. Hand-overs of one report run in order, in one lane. */
    static ActionRequest request(
            ObjectMapper mapper, Payload payload, @Nullable Long accountId, Instant reportCreatedAt) {
        return ActionRequest.keyedByIdempotency(
                ActionKind.FILE_ISSUE,
                null,
                lane(payload.feedbackId()),
                KEY_PREFIX + payload.feedbackId() + ":" + payload.generation(),
                mapper.valueToTree(payload),
                new ActionRequest.Options(
                        accountId,
                        FilingService.MAX_ATTEMPTS,
                        null,
                        null,
                        new RestoreScope.SourceTime(reportCreatedAt)));
    }

    @Override
    public ActionKind kind() {
        return ActionKind.FILE_ISSUE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(Payload.class);
    }

    /**
     * A filed issue is public or carries a mention only by the reporter's choice, so the create asks for it. A
     * withdrawn action routes a report that still waits for it again ({@link FilingService#ended}).
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        var handOver = mapper.treeToValue(payload, Payload.class);
        return filing.mayFile(handOver.feedbackId(), handOver.generation());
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
            IssueText issue = payload.issue();
            // An action from before 1.0 can have lost its mark, so a later attempt also looks. Only the mark decides
            // that nothing is created.
            if (issue == null || attempt.writeStarted() || attempt.lookFirst() || attempt.attempt() > 1) {
                Optional<ProductFeedbackIssues.Issue> found = issues.findByMarker(
                        payload.repository(), payload.feedbackId().toString(), payload.since());
                if (found.isPresent()) return done(found.get());
                if (issue == null) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
                if (attempt.writeStarted()) return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
            }
            ProductFeedbackIssues.Repository repository = payload.repository();
            if (repository.isPrivate() && !issues.isPrivate(repository).orElse(false)) {
                return new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
            }
            String type = issue.type();
            if (type != null && !issues.issueTypes(repository).contains(type)) type = null;
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            fenced = true;
            return done(issues.create(repository, issue.title(), issue.body(), type));
        } catch (ProductFeedbackIssues.Refused refused) {
            // With a mark, only the look can be refused, and that says nothing about the earlier write.
            if (attempt.writeStarted()) return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
            return new ActionResult.Failed(ActionStopReason.REJECTED);
        } catch (ProductFeedbackIssues.Held held) {
            return new ActionResult.NotWritten(HELD_WAIT);
        } catch (ProductFeedbackIssues.Limited limited) {
            // The executor waits until the limit ends. Before a write that spends no attempt.
            if (!fenced) throw limited;
            return new ActionResult.NotWritten(ActionExecutor.waitAfter(limited, attempt.attempt()));
        } catch (RuntimeException unclear) {
            // GitHub may hold the issue: the next attempt looks for it by its marker and does not write again.
            return fenced || attempt.writeStarted()
                    ? new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()))
                    : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
        }
    }

    private ActionResult done(ProductFeedbackIssues.Issue issue) {
        return new ActionResult.Done(ref(issue, null));
    }

    private String ref(ProductFeedbackIssues.Issue issue, ProductFeedbackIssues.@Nullable Repository movedTo) {
        return mapper.writeValueAsString(new Ref(issue.number(), issue.nodeId(), issue.url(), movedTo));
    }

    /**
     * Reads back the issue of a hand-over that a restore left live, by the report's marker. A public issue keeps that
     * marker when it moves to the private repository, so the check also reads there. An issue found there is recorded
     * where it is now, and the report is never filed public again. The check does not read the promotion marker. A
     * promoted report's private issue stays where it was filed, closed, so the first read finds it, and the filing
     * records that private issue. The follow-up then reads the {@code /publish} on it again, and {@link
     * FollowService#publish} finds the public issue by its promotion marker before it writes, so it records that issue
     * and creates none. That repair needs the filing, the {@code /publish} comment and a reachable public destination.
     * A report that is erased first, as a replayed erasure is, leaves its public issue with no cleanup record and no
     * maintainer step: {@code docs/contributor/outbox.mdx} names that limit.
     *
     * <p>A read that finds nothing proves the issue absent only when no attempt before the restore started a create.
     */
    @Override
    public CheckResult check(ActionCheck check) {
        Payload payload = mapper.treeToValue(check.payload(), Payload.class);
        String marker = payload.feedbackId().toString();
        var filed = issues.findByMarker(payload.repository(), marker, payload.since());
        if (filed.isPresent()) return new CheckResult.Found(ref(filed.get(), null));
        var destination = destinations.current();
        if (payload.repository().isPrivate() || destination.getPrivateRepository() == null) return nothingFound(check);
        // The app cannot reach the repository that may hold the moved issue, so its absence is not proved.
        var moved = destination.reachPrivateRepository(issues).orElse(null);
        if (moved == null) return new CheckResult.Unknown();
        return issues.findByMarker(moved, marker, payload.since())
                .<CheckResult>map(issue -> new CheckResult.Found(ref(issue, moved)))
                .orElseGet(() -> nothingFound(check));
    }

    /** What a complete read without the marker says about an action that writes on GitHub once. */
    static CheckResult nothingFound(ActionCheck check) {
        return check.mayHaveWritten()
                ? new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name())
                : new CheckResult.Absent();
    }

    @Override
    public void holdOwner(ActionRef action) {
        filing.hold(reportOf(action.idempotencyKey()));
    }

    /** The key is {@code file_issue:<report>:<generation>}, as {@link #request} writes it. */
    @Override
    public void ended(ActionEnded ended) {
        String key = ended.idempotencyKey().substring(KEY_PREFIX.length());
        int split = key.lastIndexOf(':');
        String ref = ended.readbackRef();
        filing.ended(
                reportOf(ended.idempotencyKey()),
                Integer.parseInt(key.substring(split + 1)),
                ended,
                ended.state() == ActionState.DONE && ref != null ? mapper.readValue(ref, Ref.class) : null);
    }

    private static UUID reportOf(String key) {
        return UUID.fromString(key.substring(KEY_PREFIX.length(), key.lastIndexOf(':')));
    }
}
