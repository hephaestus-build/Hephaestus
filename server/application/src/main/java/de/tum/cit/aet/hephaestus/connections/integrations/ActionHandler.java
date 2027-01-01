package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import java.util.List;
import java.util.Objects;

/** One handler per action. The executor supplies a read-only client for the search. */
@org.springframework.modulith.NamedInterface(name = "integrations", propagate = false)
public interface ActionHandler<T> {
    PerformResult perform(Action<T, ActionClient> action);

    FindResult find(Action<T, ConnectionClient> action);

    interface Reversible<T> extends ActionHandler<T> {
        UndoResult undo(PerformedAction<T, ActionClient> action);
    }

    enum Absence {
        PROVES_NO_EFFECT,
        INCONCLUSIVE
    }

    sealed interface Binding<T> {
        String name();

        Class<T> input();

        Absence absence();

        ActionHandler<T> handler();
    }

    record ReversibleAction<T>(String name, Class<T> input, Absence absence, Reversible<T> handler)
            implements Binding<T> {}

    record Irreversible<T>(String name, Class<T> input, Absence absence, ActionHandler<T> handler)
            implements Binding<T> {}

    interface EditTarget {
        String originalKey();

        Location location();
    }

    record Edit<T extends EditTarget>(
            String name, Class<T> input, Absence absence, ActionHandler<T> handler, ReversibleAction<?> coveredBy)
            implements Binding<T> {
        public Edit {
            Objects.requireNonNull(coveredBy);
        }
    }

    record Location(String object, String place) {
        public Location {
            if (object.isBlank() || place.isBlank()) throw new IllegalArgumentException("Incomplete location");
        }
    }

    sealed interface PerformResult permits Performed, Failure {}

    sealed interface FindResult permits Performed, Failure, FindResult.Missing {
        enum Missing implements FindResult {
            ABSENT
        }
    }

    record Performed(List<Location> locations) implements PerformResult, FindResult {
        public Performed {
            locations = List.copyOf(locations);
            if (locations.isEmpty()) throw new IllegalArgumentException("Missing action location");
        }
    }

    enum Failure implements PerformResult, FindResult {
        UNKNOWN,
        REFUSED
    }

    enum UndoResult {
        UNDONE,
        UNKNOWN,
        REFUSED
    }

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
