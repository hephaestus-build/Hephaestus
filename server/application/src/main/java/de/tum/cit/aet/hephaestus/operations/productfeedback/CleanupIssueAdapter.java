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
 * Scrubs the GitHub issue of one erased report ({@link ActionKind#CLEANUP_ISSUE}) through {@link CleanupService}. The
 * action holds no person data: its record names the repository and the issue.
 */
@Component
@ConditionalOnServerRole
class CleanupIssueAdapter implements ActionAdapter, RestoreFollowUp {

    private static final String KEY_PREFIX = "cleanup:";

    /** Enough attempts at the longest backoff to last until the record expires and a maintainer takes over. */
    private static final int MAX_ATTEMPTS = 1_000;

    record Payload(UUID recordId) {}

    private final CleanupService cleanup;
    private final ObjectMapper mapper;

    CleanupIssueAdapter(CleanupService cleanup, ObjectMapper mapper) {
        this.cleanup = cleanup;
        this.mapper = mapper;
    }

    static ActionRequest request(ObjectMapper mapper, UUID recordId, Instant until) {
        return ActionRequest.keyedByIdempotency(
                ActionKind.CLEANUP_ISSUE,
                null,
                KEY_PREFIX + recordId,
                KEY_PREFIX + recordId,
                mapper.valueToTree(new Payload(recordId)),
                new ActionRequest.Options(null, MAX_ATTEMPTS, until, null, RestoreScope.NotNeeded.INSTANCE));
    }

    @Override
    public ActionKind kind() {
        return ActionKind.CLEANUP_ISSUE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(Payload.class);
    }

    /** A cleanup removes what Hephaestus wrote about an erased report. No later choice can forbid that. */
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
        return cleanup.clean(
                attempt, mapper.treeToValue(attempt.payload(), Payload.class).recordId());
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return cleanup.check(mapper.treeToValue(check.payload(), Payload.class).recordId());
    }

    @Override
    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        cleanup.located(
                mapper.treeToValue(check.payload(), Payload.class).recordId(), (CleanupService.FoundIssue) data);
    }

    @Override
    public void holdOwner(ActionRef action) {
        cleanup.hold(recordOf(action.idempotencyKey()));
    }

    @Override
    public void ended(ActionEnded ended) {
        cleanup.ended(recordOf(ended.idempotencyKey()), ended.state());
    }

    private static UUID recordOf(String key) {
        return UUID.fromString(key.substring(KEY_PREFIX.length()));
    }
}
