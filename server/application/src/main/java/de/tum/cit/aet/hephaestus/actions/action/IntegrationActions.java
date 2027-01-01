package de.tum.cit.aet.hephaestus.actions.action;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionActions;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.connections.integrations.DirectMessagePermission;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.connections.integrations.UnconfirmedAction.Resolution;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The outbox owns the lease and the write marker. A lost answer permits a lookup only. */
@Service
@RequiredArgsConstructor
public class IntegrationActions implements ActionAdapter {
    private static final ActionKind KIND =
            ActionKind.readBack("INTEGRATION", "integration", RestoreScopeRule.SOURCE_TIME);
    private static final Duration RETRY = Duration.ofMinutes(1);
    private final AgentActions actions;
    private final AgentActionRepository rows;
    private final ConnectionActions permissions;
    private final OutboundEgressGuard egress;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final List<ActionDispatcher.Provider> providers;
    private final List<Authority> authorities;
    private final List<DirectMessagePermission> messages;
    public static final String PERSONAL = "personal";

    /** The owner of a session or Review checks the claim, access, audience and personal consent under lock. */
    public interface Authority {
        String name();

        boolean hold(Source source);

        ConnectionClient client(Principal owner);

        /** False once a turn has ended, including cancellation, refusal, expiry and loss of its lease. */
        boolean answering(Source source);
    }

    public record Source(
            Principal owner,
            Cause cause,
            String authority,
            String decision,
            @Nullable String item,
            Optional<String> thread,
            @Nullable State seen,
            String action,
            String key,
            boolean undo,
            List<Set<Finding>> findings,
            @Nullable Long targetAccount) {
        public Source(
                Principal owner,
                Cause cause,
                String authority,
                String decision,
                String item,
                Optional<String> thread,
                State seen,
                String action,
                String key,
                boolean undo,
                List<Set<Finding>> findings) {
            this(owner, cause, authority, decision, item, thread, seen, action, key, undo, findings, null);
        }

        public Source {
            findings = findings.stream().map(Set::copyOf).toList();
            if (owner.workspace() != cause.receiver().workspaceId()
                    || owner.connection() != cause.receiver().connectionId()
                    || cause.run().isPresent())
                throw new IllegalArgumentException("Only a live decision of this connection can write");
            if (decision.isBlank() || key.isBlank() || findings.isEmpty())
                throw new IllegalArgumentException("A delivery needs a decision, a key and at least one part");
            if (targetAccount != null) {
                if (targetAccount <= 0
                        || !PERSONAL.equals(authority)
                        || item != null
                        || seen != null
                        || thread.isPresent()
                        || undo
                        || !key.equals(decision)
                        || findings.size() != 1)
                    throw new IllegalArgumentException("A personal delivery needs one account and one receipt");
            } else {
                long work = Long.parseLong(Objects.requireNonNull(item));
                if (work <= 0 || !Long.toString(work).equals(item) || seen == null || PERSONAL.equals(authority))
                    throw new IllegalArgumentException("An item delivery needs the observed item");
            }
        }

        public String requireItem() {
            return Objects.requireNonNull(item);
        }

        public State requireState() {
            return Objects.requireNonNull(seen);
        }

        Source withdrawal() {
            return new Source(
                    owner,
                    cause,
                    authority,
                    decision,
                    requireItem(),
                    thread,
                    requireState(),
                    action,
                    key,
                    true,
                    findings);
        }

        String id(boolean removal) {
            return id(removal, key);
        }

        String id(boolean removal, String value) {
            if (targetAccount != null)
                return "integration:" + owner.workspace() + ":personal:" + targetAccount + ":" + decision;
            return "integration:" + owner.workspace() + ":" + owner.connection() + ":" + (removal ? "undo:" : "do:")
                    + value;
        }
    }

    record Payload(Source source, JsonNode target, boolean acknowledgement) {}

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

    public record Changed(Source source, Optional<State> current) {}

    public record Offered(String name, Operation operation, String instructions, boolean reversible) {}

    /** The session receives only actions the administrator and the current authenticated server both allow. */
    public List<Offered> available(ConnectionClient client) {
        var owner = client.principal();
        var provider = provider(owner);
        var supported = provider.supported(client);
        var enabled = permissions.enabled(owner);
        return provider.actions().stream()
                .filter(act -> act.operation() != Operation.DIRECT_MESSAGE)
                .filter(act -> supported.contains(act.operation()) && enabled.contains(act.operation()))
                .map(act -> new Offered(
                        act.binding().name(),
                        act.operation(),
                        act.usage().instructions(),
                        !act.undo().isEmpty()))
                .sorted(Comparator.comparing(Offered::name))
                .toList();
    }

    /** The executor also checks live server support before it sends. No network read under the event lock. */
    public Optional<String> reaction(Principal owner) {
        if (!permissions.enabled(owner).contains(Operation.REACT)) return Optional.empty();
        return provider(owner).actions().stream()
                .filter(act -> act.operation() == Operation.REACT && !act.undo().isEmpty())
                .map(act -> act.binding().name())
                .findFirst();
    }

    public boolean installed(String provider) {
        return providers.stream().anyMatch(p -> p.provider().equals(provider));
    }

    public Optional<State> current(ConnectionClient client, String item, Optional<String> thread) {
        return provider(client.principal()).current(client, item, thread);
    }

    /** A removed comment still came from Hephaestus. Never attribute it to a contributor during sync. */
    public List<String> comments(long workspaceId, List<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        var items = itemIds.stream().map(String::valueOf).distinct().toList();
        return rows.receiptsOn(workspaceId, items).stream()
                .map(raw -> mapper.readValue(raw, Receipt.class))
                .filter(receipt -> {
                    var source = receipt.source();
                    return source.owner().workspace() == workspaceId && !source.undo() && items.contains(source.item())
                            && provider(source.owner()).actions().stream()
                                    .anyMatch(act -> act.binding().name().equals(source.action())
                                            && (act.operation() == Operation.COMMENT || act.operation() == Operation.REPLY));
                })
                .flatMap(receipt -> receipt.parts().stream())
                .map(part -> part.location().object())
                .distinct()
                .toList();
    }

    public record Original(Source source, Location location, Set<Finding> findings) {}

    public record Own(String key, String name, Instant at, Optional<String> thread, String text) {}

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
    public Optional<Original> confirmedMessage(Principal owner, String item, String editName, String key) {
        return rows.liveOriginal(
                        owner.workspace(), "integration:" + owner.workspace() + ":" + owner.connection() + ":do:" + key)
                .flatMap(value -> original(owner, item, editName, value))
                .filter(o -> o.source().key().equals(key));
    }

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
    public Set<Finding> findings(long workspaceId, long connectionId, String item, MessageId message) {
        return rows.placements(workspaceId, connectionId, item, message.value()).stream()
                .map(row -> mapper.readValue(row, Receipt.class))
                .flatMap(receipt -> receipt.parts().stream())
                .filter(part -> part.location().object().equals(message.value()))
                .flatMap(part -> part.findings().stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional
    public UUID enqueue(
            Source source,
            ActionInput input,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            Instant expiresAt) {
        return queue(source, map(source, input), account, recipient, expiresAt, false);
    }

    /** A single confirmed app receipt can cover several private findings, even across items. */
    @Transactional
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
        if (!permitted(owner, target)) return;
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
                target,
                account,
                PersonIdentity.of(owner.server(), target.subject(), owner.team()),
                at.plus(Duration.ofMinutes(30)),
                false);
    }

    private boolean permitted(Principal owner, ActionInput.DirectMessage target) {
        return permissions.permits(owner, Operation.DIRECT_MESSAGE, false)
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
        queue(source, reaction, account, recipient, expiresAt, true);
        queue(source.withdrawal(), reaction, account, recipient, null, true);
    }

    private UUID queue(
            Source source,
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
                source.id(source.undo()),
                mapper.valueToTree(new Payload(source, mapper.valueToTree(target), acknowledgement)),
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
        var operation = dispatcher.declaration(source.action()).operation();
        return authority(source).hold(source) && permissions.permits(source.owner(), operation, source.undo());
    }

    @Override
    public InactiveWorkspace whileInactive(String key, JsonNode raw) {
        return mapper.treeToValue(raw, Payload.class).source().undo()
                ? InactiveWorkspace.WAITS
                : InactiveWorkspace.WITHHELD;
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
        var client = authority(source).client(source.owner());
        if (attempt.writeStarted() || attempt.lookFirst()) {
            var result = dispatcher.find(action, client);
            if (result instanceof Resolution.Confirmed confirmed && !source.undo())
                return new ActionResult.Done(
                        receipt(source, confirmed.result()),
                        confirmed.result().locations().getFirst().object());
            if (result instanceof Resolution.Absent && source.undo()) return new ActionResult.Done(null);
            if (attempt.writeStarted() && !(source.undo() && result instanceof Resolution.Confirmed))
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
            if (!attempt.fence().beginWrite(() -> egress.deliveryAllowed(operation))) throw new Refused();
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

    @Override
    public CheckResult check(ActionCheck check) {
        var payload = ActionCheck.decode(() -> payload(check.workspaceId(), check.payload()));
        var source = payload.source();
        var dispatcher = dispatcher(source);
        var result =
                dispatcher.find(action(payload, dispatcher), authority(source).client(source.owner()));
        if (result instanceof Resolution.Confirmed confirmed)
            return source.undo()
                    ? new CheckResult.Absent()
                    : new CheckResult.Found(receipt(source, confirmed.result()));
        if (result instanceof Resolution.Absent)
            return source.undo() ? new CheckResult.Found(null) : new CheckResult.Absent();
        return new CheckResult.Unprovable("unconfirmed");
    }

    public record Settling(
            long workspaceId,
            @ContentFree String authority,
            @ContentFree String decision) {}

    public record Settled(
            long workspaceId,
            @ContentFree String authority,
            @ContentFree String decision,
            ActionState state,
            ActionStopReason reason,
            @ContentFree Optional<String> nativeId) {}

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
