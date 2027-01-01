package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** One handler per action. The executor supplies a read-only client for the search. */
@NamedInterface(name = "spi", propagate = false)
public interface ActionHandler<T extends ActionHandler.Destination> {
    @NamedInterface(name = "spi", propagate = false)
    sealed interface Destination permits Target, ActionInput.DirectMessage {}

    /** Use this item and this thread for the request. They are checked against the decision before dispatch. */
    @NamedInterface(name = "spi", propagate = false)
    non-sealed interface Target extends Destination {
        String item();

        Optional<String> thread();
    }

    PerformResult perform(Action<T, ActionClient> action);

    FindResult find(Action<T, ConnectionClient> action);

    @NamedInterface(name = "spi", propagate = false)
    interface Reversible<T extends Target> extends ActionHandler<T> {
        UndoResult undo(PerformedAction<T, ActionClient> action);

        /** Read the current text under this connection. The receipt never keeps a copy of it. */
        default Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
            return Optional.empty();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    enum Absence {
        PROVES_NO_EFFECT,
        INCONCLUSIVE
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Binding<T extends Destination> {
        String name();

        Class<T> input();

        Absence absence();

        ActionHandler<T> handler();
    }

    @NamedInterface(name = "integrations", propagate = false)
    record ReversibleAction<T extends Target>(String name, Class<T> input, Absence absence, Reversible<T> handler)
            implements Binding<T> {}

    @NamedInterface(name = "integrations", propagate = false)
    record Irreversible<T extends Destination>(String name, Class<T> input, Absence absence, ActionHandler<T> handler)
            implements Binding<T> {}

    @NamedInterface(name = "spi", propagate = false)
    interface EditTarget extends Target {
        String originalKey();

        Location location();
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Edit<T extends EditTarget>(
            String name, Class<T> input, Absence absence, ActionHandler<T> handler, Set<ReversibleAction<?>> coveredBy)
            implements Binding<T> {
        public Edit {
            coveredBy = Set.copyOf(coveredBy);
            if (coveredBy.isEmpty()) throw new IllegalArgumentException("An edit needs a reversible original action");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Location(String object, String place) {
        public Location {
            if (object.isBlank() || place.isBlank()) throw new IllegalArgumentException("Incomplete location");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface PerformResult permits Performed, Failure {}

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface FindResult permits Performed, Failure, FindResult.Missing {
        @NamedInterface(name = "integrations", propagate = false)
        enum Missing implements FindResult {
            ABSENT
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Performed(List<Location> locations) implements PerformResult, FindResult {
        public Performed {
            locations = List.copyOf(locations);
            if (locations.isEmpty()) throw new IllegalArgumentException("Missing action location");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    enum Failure implements PerformResult, FindResult {
        UNKNOWN,
        REFUSED
    }

    @NamedInterface(name = "integrations", propagate = false)
    enum UndoResult {
        UNDONE,
        UNKNOWN,
        REFUSED
    }

    @NamedInterface(name = "integrations", propagate = false)
    final class Action<T, C> {
        private final String key;
        private final T target;
        private final String marker;
        private final C client;

        Action(String key, T target, String marker, C client) {
            this.key = key;
            this.target = target;
            this.marker = marker;
            this.client = client;
        }

        public String key() {
            return key;
        }

        public T target() {
            return target;
        }

        public String marker() {
            return marker;
        }

        public C client() {
            return client;
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    final class PerformedAction<T, C> {
        private final Action<T, C> original;
        private final List<Location> locations;

        PerformedAction(Action<T, C> original, Performed result) {
            this.original = original;
            locations = result.locations();
        }

        public Action<T, C> original() {
            return original;
        }

        public List<Location> locations() {
            return locations;
        }

        public C client() {
            return original.client();
        }
    }
}
