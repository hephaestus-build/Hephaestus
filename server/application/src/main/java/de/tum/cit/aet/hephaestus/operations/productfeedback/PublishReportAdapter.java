package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Carries out a maintainer's {@code /publish} on a private report ({@link ActionKind#PUBLISH_REPORT}) through
 * {@link FollowService#publish}. It runs in the report's filing lane, so it never overlaps a filing of the report.
 */
@Component
@ConditionalOnServerRole
class PublishReportAdapter implements ActionAdapter, RestoreFollowUp {

    private static final String KEY_PREFIX = "publish_report:";
    static final int MAX_ATTEMPTS = 5;

    record Payload(UUID feedbackId) {}

    private final FollowService follow;
    private final ObjectMapper mapper;

    PublishReportAdapter(FollowService follow, ObjectMapper mapper) {
        this.follow = follow;
        this.mapper = mapper;
    }

    /** One command, keyed by when it was given: a later {@code /publish} is a new command. */
    static ActionRequest request(
            ObjectMapper mapper,
            UUID feedbackId,
            Instant requestedAt,
            @Nullable Long accountId,
            Instant reportCreatedAt) {
        return ActionRequest.keyedByIdempotency(
                ActionKind.PUBLISH_REPORT,
                null,
                FileIssueAdapter.lane(feedbackId),
                KEY_PREFIX + feedbackId + ":" + requestedAt.toEpochMilli(),
                mapper.valueToTree(new Payload(feedbackId)),
                new ActionRequest.Options(
                        accountId, MAX_ATTEMPTS, null, null, new RestoreScope.SourceTime(reportCreatedAt)));
    }

    @Override
    public ActionKind kind() {
        return ActionKind.PUBLISH_REPORT;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(Payload.class);
    }

    /**
     * {@link FollowService#publish} passes its own check to the write that makes the report public. A refused report
     * still gets the comment that says so, so the action itself stays current.
     */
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
        return follow.publish(
                attempt, mapper.treeToValue(attempt.payload(), Payload.class).feedbackId());
    }

    /** The key ends with when the command was given, as {@link #request} writes it. */
    @Override
    public CheckResult check(ActionCheck check) {
        String key = check.idempotencyKey();
        return follow.checkPublish(
                mapper.treeToValue(check.payload(), Payload.class).feedbackId(),
                Instant.ofEpochMilli(Long.parseLong(key.substring(key.lastIndexOf(':') + 1))),
                check.mayHaveWritten());
    }

    @Override
    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        follow.publishLocated(
                mapper.treeToValue(check.payload(), Payload.class).feedbackId(), (FollowService.FoundRecipient) data);
    }

    @Override
    public void holdOwner(ActionRef action) {
        follow.hold(reportOf(action.idempotencyKey()));
    }

    /** The key is {@code publish_report:<report>:<requested at>}, as {@link #request} writes it. */
    @Override
    public void ended(ActionEnded ended) {
        follow.publishEnded(reportOf(ended.idempotencyKey()), ended.state());
    }

    private static UUID reportOf(String key) {
        String rest = key.substring(KEY_PREFIX.length());
        return UUID.fromString(rest.substring(0, rest.indexOf(':')));
    }
}
