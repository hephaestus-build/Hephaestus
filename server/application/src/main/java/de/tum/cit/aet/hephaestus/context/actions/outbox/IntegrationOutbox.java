package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.actions.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTools;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectMessagePermission;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction.Resolution;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The outbox owns the lease and the write marker. A lost answer permits a lookup only. */
@Service
@RequiredArgsConstructor
class IntegrationOutbox implements ToolActionAdapter, IntegrationActions {
    static final ActionKind KIND = ActionKind.readBack("INTEGRATION", "integration", RestoreScopeRule.SOURCE_TIME);
    private static final Duration RETRY = Duration.ofMinutes(1);
    /** The tool can be away for a while. After this time the removal ends as one that did not happen. */
    private static final Duration REMOVAL = Duration.ofHours(24);

    private final AgentActions actions;
    private final AgentActionRepository rows;
    private final ConnectionClients clients;
    private final ConnectionTools connections;
    private final List<SendPermission> permissions;
    private final OutboundEgressGuard egress;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    /** Read when it is needed: an integration reaches this class again through the erasure of its work. */
    private final ObjectProvider<ActionDispatcher.Provider> providers;

    private final List<Authority> authorities;
    private final List<DirectMessagePermission> messages;
    private final SyncConnections pauses;
    private final MeterRegistry meters;

    /** @param timesOff how often a switch that the action obeys was off before its decision, and null if one was off then */
    record Payload(
            Source source,
            JsonNode target,
            boolean acknowledgement,
            @Nullable Long timesOff) {}

    record Part(Location location, Set<Finding> findings) {}

    record Receipt(Source source, List<Part> parts) {
        ActionDispatcher.Recorded recorded() {
            return new ActionDispatcher.Recorded(
                    source.owner(),
                    source.action(),
                    source.key(),
                    source.requireItem(),
                    source.thread(),
                    new Performed(parts.stream().map(Part::location).toList()));
        }
    }

    /**
     * The session receives only actions that the switches and the current authenticated server both allow. A correction
     * of its own message is always allowed.
     */
    @Override
    public List<Offered> available(ConnectionClient client) {
        var owner = client.principal();
        var provider = provider(owner);
        var supported = provider.supported(client);
        boolean on = ask(owner, false, false).off() == null;
        return provider.actions().stream()
                .filter(act -> act.operation() != Operation.DIRECT_MESSAGE)
                .filter(act -> supported.contains(act.operation()) && (on || act.operation() == Operation.EDIT))
                .map(act -> new Offered(
                        act.binding().name(),
                        act.operation(),
                        act.usage().instructions(),
                        !act.undo().isEmpty(),
                        act.usage().reach()))
                .sorted(Comparator.comparing(Offered::name))
                .toList();
    }

    /** The executor also checks live server support before it sends. No network read under the event lock. */
    @Override
    public Optional<String> reaction(Principal owner) {
        if (ask(owner, false, false).off() != null) return Optional.empty();
        return provider(owner).actions().stream()
                .filter(act -> act.operation() == Operation.REACT && !act.undo().isEmpty())
                .map(act -> act.binding().name())
                .findFirst();
    }

    @Override
    public boolean installed(String provider) {
        return providers.stream().anyMatch(p -> p.provider().equals(provider));
    }

    @Override
    public Optional<State> current(ConnectionClient client, String item, Optional<String> thread) {
        return provider(client.principal()).current(client, item, thread);
    }

    /** A removed comment still came from Hephaestus. Never attribute it to a contributor during sync. */
    @Override
    public List<String> comments(long workspaceId, List<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        var items = itemIds.stream().map(String::valueOf).distinct().toList();
        return rows.receiptsOn(workspaceId, items).stream()
                .map(raw -> mapper.readValue(raw, Receipt.class))
                .filter(receipt -> {
                    var source = receipt.source();
                    return source.owner().workspace() == workspaceId
                            && !source.undo()
                            && items.contains(source.item())
                            && provider(source.owner()).actions().stream()
                                    .anyMatch(act -> act.binding().name().equals(source.action())
                                            && (act.operation() == Operation.COMMENT
                                                    || act.operation() == Operation.REPLY));
                })
                .flatMap(receipt -> receipt.parts().stream())
                .map(part -> part.location().object())
                .distinct()
                .toList();
    }

    private Optional<Original> original(Principal owner, String item, String editName, String value) {
        var receipt = mapper.readValue(value, Receipt.class);
        var source = receipt.source();
        if (!owner.equals(source.owner())
                || !item.equals(source.requireItem())
                || !source.authority().equals("session")
                || source.undo()
                || receipt.parts().size() != 1) return Optional.empty();
        var actions = dispatcher(source);
        var correction = actions.declaration(editName);
        if (correction.operation() == Operation.REPLY) {
            // Only a root comment starts its own thread. Never substitute a reply for a disabled edit.
            if (source.thread().isPresent()
                    || provider(owner).actions().stream().anyMatch(a -> a.operation() == Operation.EDIT)
                    || actions.declaration(source.action()).operation() != Operation.COMMENT) return Optional.empty();
        } else if (!(correction.binding() instanceof ActionHandler.Edit<?> edit)
                || edit.coveredBy().stream().noneMatch(a -> a.name().equals(source.action()))) return Optional.empty();
        var part = receipt.parts().getFirst();
        return Optional.of(new Original(source, part.location(), part.findings()));
    }

    @Transactional(readOnly = true)
    @Override
    public Optional<Original> confirmedMessage(Principal owner, String item, String editName, String key) {
        return rows.liveOriginal(
                        owner.workspace(), "integration:" + owner.workspace() + ":" + owner.connection() + ":do:" + key)
                .flatMap(value -> original(owner, item, editName, value))
                .filter(o -> o.source().key().equals(key));
    }

    @Override
    public List<Own> own(ConnectionClient client, String item, String editName, State seen) {
        var owner = client.principal();
        boolean reply = provider(owner).actions().stream()
                .anyMatch(a ->
                        a.operation() == Operation.REPLY && a.binding().name().equals(editName));
        return rows.own(owner.workspace(), owner.connection(), item).stream()
                .flatMap(value -> original(owner, item, editName, value).stream())
                .flatMap(o -> liveText(client, o, seen)
                        .map(text -> new Own(
                                o.source().key(),
                                o.source().action(),
                                o.source().cause().at(),
                                reply
                                        ? Optional.of(o.location().object())
                                        : o.source().thread(),
                                excerpt(text)))
                        .stream())
                .toList();
    }

    @Override
    public Optional<String> preview(ConnectionClient client, Original original, State seen) {
        var source = original.source();
        if (!client.principal().equals(source.owner()) || !source.authority().equals("session") || source.undo())
            return Optional.empty();
        return rows.liveOriginal(source.owner().workspace(), source.id(false))
                .map(value -> mapper.readValue(value, Receipt.class))
                .filter(r -> r.source().equals(source)
                        && r.parts().equals(List.of(new Part(original.location(), original.findings()))))
                .flatMap(ignored -> liveText(client, original, seen));
    }

    private Optional<String> liveText(ConnectionClient client, Original original, State seen) {
        var source = original.source();
        if (!source.requireState().version().equals(seen.version())
                || !source.requireState().audience().equals(seen.audience())) return Optional.empty();
        var binding = dispatcher(source).declaration(source.action()).binding();
        if (!(binding instanceof ActionHandler.ReversibleAction<?> action)) return Optional.empty();
        var address = new ActionInput.Address(source.requireItem(), source.thread());
        return action.handler().preview(client, address, original.location());
    }

    private static String excerpt(String text) {
        var words = text.strip();
        return words.substring(0, words.offsetByCodePoints(0, Math.min(120, words.codePointCount(0, words.length()))));
    }

    private ActionDispatcher.Provider provider(Principal owner) {
        return providers.stream()
                .filter(p -> p.provider().equals(owner.integration()))
                .reduce((first, second) -> {
                    throw new IllegalStateException("Duplicate integration");
                })
                .orElseThrow();
    }

    private Authority authority(Source source) {
        return authorities.stream()
                .filter(a -> a.name().equals(source.authority()))
                .reduce((first, second) -> {
                    throw new IllegalStateException("Duplicate action authority");
                })
                .orElseThrow();
    }

    private ConnectionClient client(Source source) {
        // Reconciliation also requires exactly one registered authority for the stored source.
        authority(source);
        return source.undo() ? clients.openForRemoval(source.owner()) : clients.open(source.owner());
    }

    private ActionDispatcher dispatcher(Source source) {
        return new ActionDispatcher(
                provider(source.owner()).actions(),
                key -> (source.undo()
                                ? rows.confirmed(source.owner().workspace(), source.id(false, key))
                                : rows.liveOriginal(source.owner().workspace(), source.id(false, key)))
                        .map(value -> mapper.readValue(value, Receipt.class))
                        .filter(receipt ->
                                source.requireItem().equals(receipt.source().item())
                                        && receipt.source().thread().equals(source.thread()))
                        .map(Receipt::recorded));
    }

    @Transactional(readOnly = true)
    @Override
    public Set<Finding> findings(long workspaceId, long connectionId, String item, MessageId message) {
        return rows.placements(workspaceId, connectionId, item, message.value()).stream()
                .map(row -> mapper.readValue(row, Receipt.class))
                .flatMap(receipt -> receipt.parts().stream())
                .filter(part -> part.location().object().equals(message.value()))
                .flatMap(part -> part.findings().stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional
    @Override
    public UUID enqueue(
            Source source,
            ActionInput input,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            Instant expiresAt) {
        return queue(source, source.id(source.undo()), map(source, input), account, recipient, expiresAt, false);
    }

    @Override
    public Set<String> removable(long workspaceId, String item) {
        return reversible(workspaceId, item).keySet();
    }

    /** What the session wrote on the item and its tool can remove, by the id of the message in the tool. */
    private Map<String, Source> reversible(long workspaceId, String item) {
        Map<String, Source> messages = new LinkedHashMap<>();
        for (var raw : rows.receiptsOn(workspaceId, List.of(item))) {
            var receipt = mapper.readValue(raw, Receipt.class);
            var source = receipt.source();
            if (!source.authority().equals("session") || receipt.parts().size() != 1) continue;
            // An edit has the same receipt as the message that it changed, and only the message can be removed.
            if (dispatcher(source).declaration(source.action()).binding() instanceof ActionHandler.ReversibleAction<?>)
                messages.putIfAbsent(receipt.parts().getFirst().location().object(), source);
        }
        return messages;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public TakeBack takeBack(long workspaceId, String item, String nativeId, String decision, Instant now) {
        var written = reversible(workspaceId, item).get(nativeId);
        if (written == null) return TakeBack.IMPOSSIBLE;
        // Each try has a key of its own. It waits in the lane of the message until an earlier one has ended.
        String removal = written.id(true);
        for (int again = 2; ; again++) {
            var earlier = actions.byKeys(workspaceId, List.of(removal)).get(removal);
            if (earlier == null) break;
            if (earlier.state() == ActionState.DONE) return TakeBack.GONE;
            removal = written.id(true) + "." + again;
        }
        var source = new Source(
                written.owner(),
                new Cause(written.cause().receiver(), Optional.empty(), decision, now),
                written.authority(),
                decision,
                written.requireItem(),
                written.thread(),
                written.requireState(),
                written.action(),
                written.key(),
                true,
                written.findings());
        queue(
                source,
                removal,
                map(source, new ActionInput.Remove(new ActionInput.Address(item, written.thread()), written.key())),
                null,
                null,
                now.plus(REMOVAL),
                false);
        return TakeBack.QUEUED;
    }

    /** A single confirmed app receipt can cover several private findings, even across items. */
    @Transactional
    @Override
    public void startMessage(long workspace, long account, UUID receipt, String text, Instant at) {
        var recipients = messages.stream()
                .flatMap(rule -> rule.recipient(workspace, account).stream())
                .limit(2)
                .toList();
        if (recipients.size() != 1) return;
        var recipient = recipients.getFirst();
        var owner = recipient.owner();
        if (owner.workspace() != workspace) throw new SecurityException("The recipient belongs to another workspace");
        var action = provider(owner).actions().stream()
                .filter(act -> act.operation() == Operation.DIRECT_MESSAGE)
                .findFirst();
        if (action.isEmpty()) return;
        var target = new ActionInput.DirectMessage(account, recipient.subject(), text);
        if (!permitted(owner, target) || ask(owner, true, false).off() != null) return;
        var id = receipt.toString();
        var cause = new Cause(new Receiver(workspace, owner.connection()), Optional.empty(), id, at);
        var source = new Source(
                owner,
                cause,
                PERSONAL,
                id,
                null,
                Optional.empty(),
                null,
                action.orElseThrow().binding().name(),
                id,
                false,
                List.of(Set.of()),
                account);
        queue(
                source,
                source.id(false),
                target,
                account,
                PersonIdentity.of(owner.server(), target.subject(), owner.team()),
                at.plus(Duration.ofMinutes(30)),
                false);
    }

    private boolean permitted(Principal owner, ActionInput.DirectMessage target) {
        return connections.hold(owner)
                && messages.stream().anyMatch(rule -> rule.allows(owner, target.accountId(), target.subject()));
    }

    private ActionHandler.Target map(Source source, ActionInput input) {
        requireAddress(source, input.address());
        if (input instanceof ActionInput.Remove remove
                ? !source.undo() || !source.key().equals(remove.originalKey())
                : source.undo()) throw new SecurityException("Removal requires the original action key");
        return dispatcher(source).declaration(source.action()).target(input, source.requireState());
    }

    /** Both rows commit together. The withdrawal waits in the same lane even if the answering process exits. */
    @Transactional
    @Override
    public void acknowledge(
            Source source,
            ActionInput.React input,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            Instant expiresAt) {
        var declaration = dispatcher(source).declaration(source.action());
        if (source.undo()
                || declaration.operation() != Operation.REACT
                || declaration.undo().isEmpty())
            throw new IllegalArgumentException("Only a reaction that can be removed can acknowledge a question");
        var reaction = map(source, input);
        queue(source, source.id(false), reaction, account, recipient, expiresAt, true);
        queue(source.withdrawal(), source.id(true), reaction, account, recipient, null, true);
    }

    private UUID queue(
            Source source,
            String idempotencyKey,
            ActionHandler.Destination target,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            @Nullable Instant expiresAt,
            boolean acknowledgement) {
        var binding = dispatcher(source).declaration(source.action()).binding();
        if (source.undo() && !(binding instanceof ActionHandler.ReversibleAction<?>))
            throw new IllegalArgumentException("This action cannot be undone");
        if (!binding.input().isInstance(target))
            throw new IllegalArgumentException("Wrong input for " + source.action());
        requireAddress(source, target);
        var request = ActionRequest.keyedByIdempotency(
                KIND,
                source.owner().workspace(),
                source.id(false),
                idempotencyKey,
                mapper.valueToTree(new Payload(source, mapper.valueToTree(target), acknowledgement, timesOff(source))),
                new ActionRequest.Options(
                        account,
                        6,
                        expiresAt,
                        recipient,
                        new RestoreScope.SourceTime(source.cause().at())));
        return actions.enqueue(source.undo() ? request.removing() : request);
    }

    @Override
    public ActionKind kind() {
        return KIND;
    }

    private static void requireAddress(Source source, ActionHandler.Destination destination) {
        if (destination instanceof ActionInput.DirectMessage message) {
            if (!Objects.equals(source.targetAccount(), message.accountId()))
                throw new SecurityException("The direct message belongs to another account");
            return;
        }
        var target = (ActionHandler.Target) destination;
        if (!source.requireItem().equals(target.item()) || !source.thread().equals(target.thread()))
            throw new SecurityException("The action target does not match the authorized item and thread");
    }

    private Payload payload(@Nullable Long workspace, JsonNode raw) {
        var payload = mapper.treeToValue(raw, Payload.class);
        if (!Objects.equals(workspace, payload.source().owner().workspace()))
            throw new SecurityException("Wrong workspace");
        return payload;
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode raw, boolean writeStarted) {
        var payload = payload(workspaceId, raw);
        var source = payload.source();
        if (payload.acknowledgement() && !source.undo() && !authority(source).answering(source)) return false;
        var dispatcher = dispatcher(source);
        var action = action(payload, dispatcher);
        if (action.target() instanceof ActionInput.DirectMessage message)
            return authority(source).hold(source) && permitted(source.owner(), message);
        return authority(source).hold(source) && connections.hold(source.owner());
    }

    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode raw, boolean writeStarted) {
        var payload = payload(workspaceId, raw);
        var source = payload.source();
        // Hephaestus can always correct and remove what it wrote itself.
        if (source.undo() || dispatcher(source).declaration(source.action()).operation() == Operation.EDIT) return null;
        var message = message(source);
        var now = SendPermission.hold(permissions, message);
        if (now.off() != null) return now.off().reason();
        return Objects.equals(payload.timesOff(), now.timesOff()) ? null : ActionStopReason.OFF_MEANWHILE;
    }

    private static SendPermission.Message message(Source source) {
        return new SendPermission.Message(
                source.owner().workspace(),
                source.owner().connection(),
                source.targetAccount() != null,
                source.findings().stream().anyMatch(part -> !part.isEmpty()));
    }

    private SendPermission.Answer ask(SendPermission.Message message) {
        return SendPermission.ask(permissions, message);
    }

    private SendPermission.Answer ask(Principal owner, boolean direct, boolean findings) {
        return ask(new SendPermission.Message(owner.workspace(), owner.connection(), direct, findings));
    }

    private @Nullable Long timesOff(Source source) {
        var now = ask(message(source));
        return now.off() == null ? now.timesOff() : null;
    }

    @Override
    public InactiveWorkspace whileInactive(String key, JsonNode raw) {
        return mapper.treeToValue(raw, Payload.class).source().undo()
                ? InactiveWorkspace.WAITS
                : InactiveWorkspace.WITHHELD;
    }

    /** A removal goes out also while an admin pauses the connection: an erasure does not wait for that admin. */
    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode raw) {
        var source = payload(workspaceId, raw).source();
        var owner = source.owner();
        return source.undo()
                ? pauses.suspended(owner.workspace(), owner.connection())
                : pauses.paused(owner.workspace(), owner.connection());
    }

    private UnconfirmedAction<?> action(Payload payload, ActionDispatcher dispatcher) {
        var source = payload.source();
        var binding = dispatcher.declaration(source.action()).binding();
        var target = mapper.treeToValue(payload.target(), binding.input());
        requireAddress(source, target);
        return new UnconfirmedAction<>(
                source.owner(),
                source.action(),
                source.key(),
                DeliveryKeys.fromIdempotencyKey(KIND.keyPrefix(), source.owner().workspace(), source.id(false)),
                target);
    }

    private String receipt(Source source, Performed result) {
        if (source.findings().size() != result.locations().size())
            throw new IllegalArgumentException("The receipt must identify each written part");
        var parts = new ArrayList<Part>();
        for (int i = 0; i < result.locations().size(); i++)
            parts.add(new Part(result.locations().get(i), source.findings().get(i)));
        return mapper.writeValueAsString(new Receipt(source, parts));
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        var payload = payload(attempt.workspaceId(), attempt.payload());
        var source = payload.source();
        var dispatcher = dispatcher(source);
        var action = action(payload, dispatcher);
        if (payload.acknowledgement() && source.undo() && !attempt.writeStarted()) {
            if (rows.confirmed(source.owner().workspace(), source.id(false)).isEmpty())
                return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            if (authority(source).answering(source)) return new ActionResult.Defer(Duration.ofSeconds(2));
        }
        var client = client(source);
        if (attempt.writeStarted() || attempt.lookFirst()) {
            var result = dispatcher.find(action, client);
            if (result instanceof Resolution.Confirmed confirmed && !source.undo())
                return new ActionResult.Done(
                        receipt(source, confirmed.result()),
                        confirmed.result().locations().getFirst().object());
            if (result instanceof Resolution.Absent && source.undo()) return new ActionResult.Done(null);
            // A tool that no longer has the comment answers a second removal like the first, so a removal goes again.
            boolean again = source.undo() && result != Resolution.Unresolved.ADMINISTRATOR;
            if (attempt.writeStarted() && !again)
                return result instanceof Resolution.Absent
                        ? new ActionResult.Failed(ActionStopReason.ABSENT)
                        : new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        }
        if (!egress.deliveryAllowed("integration")) return new ActionResult.Defer(RETRY);
        var integration = provider(source.owner());
        var act = dispatcher.declaration(source.action());
        if (!integration.supported(client).contains(act.operation()))
            return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        ProviderWriteGuard guard = operation -> {
            // A handler can read while preparing the request. Recheck after its last read and before the lease fence.
            if (!source.undo() && source.targetAccount() == null) {
                var latest = integration.current(client, source.requireItem(), source.thread());
                if (!latest.equals(Optional.of(source.requireState()))) {
                    events.publishEvent(new Changed(source, latest));
                    throw new Superseded();
                }
            }
            var prepared = authority(source).prepare(source);
            var fence = attempt.fence();
            boolean begun = prepared.isPresent()
                    ? prepared.get().call(() -> fence.beginWrite(() -> egress.deliveryAllowed(operation)))
                    : fence.beginWrite(() -> egress.deliveryAllowed(operation));
            if (!begun) throw new Refused();
        };
        try {
            if (source.undo())
                return switch (dispatcher.undo(action, client, guard)) {
                    case UNDONE -> new ActionResult.Done(null);
                    case REFUSED -> new ActionResult.Failed(ActionStopReason.REJECTED);
                    case UNKNOWN -> new ActionResult.Reread(RETRY);
                };
            return switch (dispatcher.perform(action, client, guard)) {
                case Performed done ->
                    new ActionResult.Done(
                            receipt(source, done), done.locations().getFirst().object());
                case ActionHandler.Failure.REFUSED -> new ActionResult.Failed(ActionStopReason.REJECTED);
                case ActionHandler.Failure.UNKNOWN -> new ActionResult.Reread(RETRY);
            };
        } catch (Superseded ignored) {
            return new ActionResult.Cancelled(ActionStopReason.SUPERSEDED);
        } catch (Refused ignored) {
            return new ActionResult.Abandoned();
        }
    }

    private static final class Superseded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** Empty when this server runs without the tool, or this release does not declare the action. */
    private Optional<Operation> operation(Source source) {
        return providers.stream()
                .filter(provider -> provider.provider().equals(source.owner().integration()))
                .flatMap(provider -> provider.actions().stream())
                .filter(act -> act.binding().name().equals(source.action()))
                .map(Act::operation)
                .findFirst();
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var payload = ActionCheck.decode(() -> payload(check.workspaceId(), check.payload()));
        var source = payload.source();
        var dispatcher = dispatcher(source);
        var result = dispatcher.find(action(payload, dispatcher), client(source));
        if (result instanceof Resolution.Confirmed confirmed)
            return source.undo()
                    ? new CheckResult.Absent()
                    : new CheckResult.Found(receipt(source, confirmed.result()));
        if (result instanceof Resolution.Absent)
            return source.undo() ? new CheckResult.Found(null) : new CheckResult.Absent();
        return new CheckResult.Unprovable("unconfirmed");
    }

    /** Names no item and no person. Nothing looks at the tool again, so an operator has only this count. */
    private void countUncertain(Source source) {
        Counter.builder(CoreMetrics.ACTION_INTEGRATION_UNCERTAIN)
                .description("Actions in a connected tool whose effect nobody knows")
                .tag("integration", source.owner().integration())
                .tag("operation", operation(source).map(Operation::name).orElse("UNKNOWN"))
                .tag("removal", Boolean.toString(source.undo()))
                .register(meters)
                .increment();
    }

    private Optional<Source> decision(@Nullable Long workspace, UUID id) {
        if (workspace == null) return Optional.empty();
        return rows.integrationDecision(workspace, id)
                .map(json -> mapper.readValue(json, Source.class))
                .filter(source -> source.owner().workspace() == workspace);
    }

    @Override
    public void holdOwner(ActionRef action) {
        decision(action.workspaceId(), action.id())
                .ifPresent(source -> events.publishEvent(
                        new Settling(source.owner().workspace(), source.authority(), source.decision())));
    }

    @Override
    public void ended(ActionEnded ended) {
        decision(ended.workspaceId(), ended.id()).ifPresent(source -> {
            if (ended.state() == ActionState.UNCERTAIN) TransactionCallbacks.afterCommit(() -> countUncertain(source));
            var nativeId = Optional.ofNullable(ended.readbackRef())
                    .map(raw -> mapper.readValue(raw, Receipt.class))
                    .map(receipt -> receipt.parts().getFirst().location().object());
            events.publishEvent(new Settled(
                    source.owner().workspace(),
                    source.authority(),
                    source.decision(),
                    ended.state(),
                    ended.reason(),
                    nativeId));
        });
    }
}
