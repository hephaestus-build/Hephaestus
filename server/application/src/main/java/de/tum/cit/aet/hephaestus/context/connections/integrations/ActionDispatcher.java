package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Action;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Binding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Edit;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.EditTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.FindResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.PerformResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.PerformedAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.ReversibleAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction.Resolution;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;

/** Resolve a stored action with its registered handler and the current authenticated principal. */
@NamedInterface(name = "integrations", propagate = false)
public final class ActionDispatcher {
    /** Actions can check a target, without access to the sync, content or credential APIs. */
    @NamedInterface(name = "integrations", propagate = false)
    public sealed interface Provider permits Integration {
        String provider();

        List<Act<?>> actions();

        Set<Operation> supported(ConnectionClient client);

        Optional<State> current(ConnectionClient client, String item, Optional<String> thread);
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Recorded(
            Principal owner, String kind, String deliveryId, String item, Optional<String> thread, Performed result) {
        boolean at(ActionHandler.Destination destination) {
            return destination instanceof ActionHandler.Target target
                    && item.equals(target.item())
                    && thread.equals(target.thread());
        }
    }

    private final Map<String, Act<?>> handlers;
    private final Function<String, Optional<Recorded>> recorded;

    public ActionDispatcher(Collection<Act<?>> bindings, Function<String, Optional<Recorded>> recorded) {
        this.handlers = bindings.stream()
                .collect(Collectors.toUnmodifiableMap(a -> a.binding().name(), a -> a));
        this.recorded = recorded;
    }

    public Act<?> declaration(String kind) {
        var registered = handlers.get(kind);
        if (registered == null) throw new IllegalArgumentException("The integration did not declare action " + kind);
        return registered;
    }

    private Binding<?> binding(UnconfirmedAction<?> action, ReadClient client) {
        if (!action.owner().equals(client.principal())) throw new SecurityException("Different account or server");
        var binding = declaration(action.kind()).binding();
        if (!binding.input().isInstance(action.target()))
            throw new IllegalArgumentException("Unregistered action or wrong input");
        if (binding instanceof Edit<?> edit) {
            var target = (EditTarget) action.target();
            var original = recorded.apply(target.originalKey()).orElseThrow();
            if (!original.at(target)
                    || !original.owner().equals(action.owner())
                    || !original.deliveryId().equals(target.originalKey())
                    || !edit.coveredBy().contains(declaration(original.kind()).binding())
                    || !original.result().locations().contains(target.location()))
                throw new SecurityException("The edit does not name the original action and location");
        }
        return binding;
    }

    public Resolution find(UnconfirmedAction<?> action, ConnectionClient client) {
        if (!action.owner().equals(client.principal())) return Resolution.Unresolved.ADMINISTRATOR;
        return findRegistered(action, client, binding(action, client));
    }

    private <T extends ActionHandler.Destination> Resolution findRegistered(
            UnconfirmedAction<?> action, ConnectionClient client, Binding<T> binding) {
        var found = binding.handler().find(request(action, binding, client));
        if (found instanceof Performed performed) return new Resolution.Confirmed(performed);
        if (found == FindResult.Missing.ABSENT && binding.absence() == Absence.PROVES_NO_EFFECT)
            return Resolution.Absent.NO_COPY;
        return Resolution.Unresolved.UNKNOWN;
    }

    public PerformResult perform(UnconfirmedAction<?> action, ConnectionClient client, ProviderWriteGuard guard) {
        var binding = binding(action, client);
        return Requests.attempt(
                client,
                declaration(action.kind()).perform(),
                guard,
                writer -> performRegistered(action, writer, binding));
    }

    private <T extends ActionHandler.Destination> PerformResult performRegistered(
            UnconfirmedAction<?> action, ActionClient client, Binding<T> binding) {
        return binding.handler().perform(request(action, binding, client));
    }

    public UndoResult undo(UnconfirmedAction<?> action, ConnectionClient client, ProviderWriteGuard guard) {
        if (!(binding(action, client) instanceof ReversibleAction<?> reversible))
            throw new IllegalArgumentException("This action has no undo");
        var original = recorded.apply(action.deliveryId()).orElseThrow();
        if (!original.at(action.target())
                || !original.deliveryId().equals(action.deliveryId())
                || !original.owner().equals(action.owner())
                || !original.kind().equals(action.kind())) throw new SecurityException("Wrong original action");
        return Requests.attempt(
                client,
                declaration(action.kind()).undo(),
                guard,
                writer -> undoRegistered(action, writer, reversible, original.result()));
    }

    private <T extends ActionHandler.Target> UndoResult undoRegistered(
            UnconfirmedAction<?> action, ActionClient client, ReversibleAction<T> binding, Performed result) {
        return binding.handler().undo(new PerformedAction<>(request(action, binding, client), result));
    }

    private static <T extends ActionHandler.Destination, C> Action<T, C> request(
            UnconfirmedAction<?> action, Binding<T> binding, C client) {
        return new Action<>(action.deliveryId(), binding.input().cast(action.target()), action.marker(), client);
    }
}
