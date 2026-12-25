package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves or reopens one thread on the work ({@link ActionKind#RESOLVE_FEEDBACK_THREAD}). Each attempt reads the
 * thread back before it changes it, so an attempt whose write may have started is safe to repeat.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadResolutionAdapter implements ToolActionAdapter {
    private final FeedbackThreadResolutionService service;
    private final ActiveConnections sources;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return ActionKind.RESOLVE_FEEDBACK_THREAD;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(FeedbackThreadResolver.Payload.class);
    }

    /** {@link FeedbackThreadSteps#begin} checks the ask and holds its row while the write starts. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WAITS;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        return sources.providerSuspended(Objects.requireNonNull(workspaceId));
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        return service.execute(attempt, mapper.treeToValue(attempt.payload(), FeedbackThreadResolver.Payload.class));
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return service.check(
                Objects.requireNonNull(check.workspaceId()),
                mapper.treeToValue(check.payload(), FeedbackThreadResolver.Payload.class));
    }

    @Override
    public void holdOwner(ActionRef action) {
        service.hold(
                Objects.requireNonNull(action.workspaceId()),
                ask(action.idempotencyKey()).resolutionId());
    }

    @Override
    public void ended(ActionEnded ended) {
        service.ended(Objects.requireNonNull(ended.workspaceId()), ask(ended.idempotencyKey()), ended.state());
    }

    /** The key is {@code feedback-thread:<resolution>:<generation>:<direction>}; an ended row keeps no payload. */
    private static FeedbackThreadResolver.Payload ask(String key) {
        int resolution = key.indexOf(':') + 1;
        int generation = resolution + 37;
        return new FeedbackThreadResolver.Payload(
                UUID.fromString(key.substring(resolution, generation - 1)),
                Integer.parseInt(key.substring(generation, key.indexOf(':', generation))));
    }
}
