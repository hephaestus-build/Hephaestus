package de.tum.cit.aet.hephaestus.context.commands.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRef;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.context.commands.action.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.contract.Message;
import de.tum.cit.aet.hephaestus.context.commands.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.context.commands.contract.Messages;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.spi.RequestAnswerText;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** After a write that may have reached the provider, an attempt only reads. A restore check can allow a new write. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewCommandReplyAdapter implements Messages, ToolActionAdapter {
    /** One answer to a review command. Every attempt checks the command and its reply marker before posting. */
    public static final ActionKind KIND =
            ActionKind.readBack("REVIEW_COMMAND_REPLY", "reply", RestoreScopeRule.NOT_NEEDED);

    private static final Duration SHORTEST_WAIT = Duration.ofSeconds(1);

    private final AgentActions actions;
    private final List<ScmCommentReplySink> sinks;
    private final ActiveConnections connections;
    private final ConnectionLocks locks;
    private final MessageOwner owner;
    private final RequestAnswerText answerText;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** @param connectionId the connection when the answer was queued; null when there was none, or in an older row */
    record Payload(
            IntegrationKind provider,
            String command,
            long itemId,
            String address,
            String text,
            @Nullable Long connectionId) {}

    @Override
    public void want(Message message) {
        var place = message.place();
        var provider = IntegrationKind.fromName(place.tool());
        var payload = new Payload(
                provider, place.repliesTo(), place.itemId(), place.address(), message.text(), place.connectionId());
        actions.enqueue(ActionRequest.keyedByIdempotency(
                kind(),
                message.workspaceId(),
                message.key(),
                message.key(),
                mapper.valueToTree(payload),
                new ActionRequest.Options(null, 10, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }

    @Override
    public ActionKind kind() {
        return KIND;
    }

    private Optional<ScmCommentReplySink> sink(Payload payload) {
        return sinks.stream().filter(s -> s.kind().equals(payload.provider())).findFirst();
    }

    /**
     * An answer goes out only while its owner agrees, through the connection that it was queued under. The connection
     * stays held until the start of the write commits. A second write asks again.
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        long workspace = Objects.requireNonNull(workspaceId);
        var answer = mapper.treeToValue(payload, Payload.class);
        Long connection = answer.connectionId();
        if (connection == null) return false;
        var place = new Message.Place(
                answer.provider().name(), connection, answer.itemId(), answer.address(), answer.command());
        return owner.mayGo(workspace, place) && locks.shareActive(workspace, connection);
    }

    /** An answer to a command ends no domain row. */
    @Override
    public void holdOwner(ActionRef action) {}

    @Override
    public void ended(ActionEnded ended) {}

    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WITHHELD;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        Long connection = mapper.treeToValue(payload, Payload.class).connectionId();
        return connection != null
                && connections
                        .findActive(Objects.requireNonNull(workspaceId), connection)
                        .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                        .isPresent();
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var payload = mapper.treeToValue(attempt.payload(), Payload.class);
        var sink = sink(payload).orElse(null);
        if (sink == null) return new ActionResult.Failed(ActionStopReason.NOT_CONFIGURED);
        try {
            return answer(sink, workspaceId, payload, attempt);
        } catch (RuntimeException failure) {
            var limited = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            // The readback of an earlier write spends its attempt, so the executor decides that one.
            if (limited == null || attempt.writeStarted()) throw failure;
            // A provider that limits a write did not write, so the wait costs no attempt.
            Duration wait = Duration.between(clock.instant(), limited.until());
            return new ActionResult.NotWritten(wait.compareTo(SHORTEST_WAIT) > 0 ? wait : SHORTEST_WAIT);
        }
    }

    private ActionResult answer(ScmCommentReplySink sink, long workspaceId, Payload payload, ActionAttempt attempt) {
        String marker = DeliveryKeys.replyMarker(attempt.deliveryKey());
        // Even a new admission can follow a restore or the expiry of a previous receipt.
        // A suspended workspace still reads its started answer back.
        var purpose = attempt.writeStarted() ? ConnectionPurpose.STARTED_WRITE : ConnectionPurpose.WORK;
        Long connection = payload.connectionId();
        if (connection == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        ScmCommentReplySink.Target target;
        try {
            target = sink.read(workspaceId, connection, purpose, payload.address(), payload.command(), marker);
        } catch (ConnectionEndedException ended) {
            // A rotated credential permits another attempt. A replacement connection cannot inherit the reply.
            if (attempt.writeStarted()
                    || connections.findActive(workspaceId, connection).isPresent()) throw ended;
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        }
        if (target.receipt() != null) return new ActionResult.Done(target.receipt());
        // Somebody can have deleted the answer of an earlier write. Not found is no proof that nothing was posted.
        if (attempt.writeStarted()) return new ActionResult.Reread(ActionExecutor.backoff(attempt.attempt()));
        if (!target.commandPresent()) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        // The executor retries exceptions before the fence and schedules a readback for exceptions after it. So a text
        // that cannot be built fails before the fence.
        String body = answerText.requestAnswer(workspaceId, payload.itemId(), payload.text()) + "\n" + marker;
        if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
        try {
            return new ActionResult.Done(sink.reply(workspaceId, connection, target, body));
        } catch (OutboundEgressSuppressedException suppressed) {
            return new ActionResult.Cancelled(ActionStopReason.SILENCED);
        }
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var payload = ActionCheck.decode(() -> mapper.treeToValue(check.payload(), Payload.class));
        var sink = sink(payload).orElse(null);
        if (sink == null || payload.connectionId() == null) return new CheckResult.Unknown();
        ScmCommentReplySink.Target target;
        try {
            target = sink.read(
                    Objects.requireNonNull(check.workspaceId()),
                    payload.connectionId(),
                    ConnectionPurpose.WORK,
                    payload.address(),
                    payload.command(),
                    DeliveryKeys.replyMarker(check.deliveryKey()));
        } catch (ScmCommentReplySink.ForeignAnswerException foreign) {
            // No later read can change who wrote the answer, and a check that repeats holds every send.
            return new CheckResult.Unprovable("foreign-marker");
        }
        return target.receipt() == null ? new CheckResult.Absent() : new CheckResult.Found(target.receipt());
    }
}
