package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.spi.ReviewCommandReplies;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A command has one answer even if the event, the attempt or the provider's response is lost. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewCommandReplyAdapter implements ReviewCommandReplies, ActionAdapter {
    private final AgentActions actions;
    private final List<ScmCommentReplySink> sinks;
    private final ConnectionQueries.Activity connections;
    private final WorkDeliveryTarget targets;
    private final ObjectMapper mapper;

    /** @param connectionId the connection when the answer was queued; null when there was none, or in an older row */
    record Payload(
            IntegrationKind provider,
            String command,
            long itemId,
            String address,
            String text,
            @Nullable Long connectionId) {}

    @Override
    public void reply(
            IntegrationKind provider, String command, long workspaceId, long itemId, String address, String text) {
        String key = "review-command:" + workspaceId + ":" + provider + ":" + command;
        var payload = new Payload(
                provider,
                command,
                itemId,
                address,
                text,
                connections.findActiveId(workspaceId, provider).orElse(null));
        actions.enqueue(ActionRequest.keyedByIdempotency(
                kind(),
                workspaceId,
                key,
                key,
                mapper.valueToTree(payload),
                new ActionRequest.Options(null, 10, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }

    @Override
    public ActionKind kind() {
        return ActionKind.REVIEW_COMMAND_REPLY;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(Payload.class);
    }

    private Optional<ScmCommentReplySink> sink(Payload payload) {
        return sinks.stream().filter(s -> s.kind() == payload.provider()).findFirst();
    }

    /**
     * An answer goes out only while the workspace still monitors the work, through the connection that it was queued
     * under. The connection stays held until the start of the write commits. A second write asks again.
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        long workspace = Objects.requireNonNull(workspaceId);
        var answer = mapper.treeToValue(payload, Payload.class);
        Long connection = answer.connectionId() != null
                ? answer.connectionId()
                : connections.findActiveId(workspace, answer.provider()).orElse(null);
        return connection != null
                && connections.holdForActivity(workspace, connection)
                && targets.find(workspace, answer.itemId()).isPresent();
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var payload = mapper.treeToValue(attempt.payload(), Payload.class);
        var sink = sink(payload).orElse(null);
        if (sink == null) return new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED);
        String marker = DeliveryKeys.replyMarker(attempt.deliveryKey());
        // Even a new admission can follow a restore or the expiry of a previous receipt.
        var target = sink.read(workspaceId, payload.address(), payload.command(), marker);
        if (target.receipt() != null) return new ActionResult.Done(target.receipt());
        if (!target.commandPresent()) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        // The executor retries exceptions before the fence and schedules a readback for exceptions after it.
        if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
        try {
            return new ActionResult.Done(sink.reply(workspaceId, payload.itemId(), target, payload.text(), marker));
        } catch (OutboundEgressSuppressedException suppressed) {
            return new ActionResult.Cancelled(ActionStopReason.SILENCED);
        }
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var payload = mapper.treeToValue(check.payload(), Payload.class);
        var sink = sink(payload).orElse(null);
        if (sink == null) return new CheckResult.Unknown();
        var target = sink.read(
                Objects.requireNonNull(check.workspaceId()),
                payload.address(),
                payload.command(),
                DeliveryKeys.replyMarker(check.deliveryKey()));
        return target.receipt() == null ? new CheckResult.Absent() : new CheckResult.Found(target.receipt());
    }
}
