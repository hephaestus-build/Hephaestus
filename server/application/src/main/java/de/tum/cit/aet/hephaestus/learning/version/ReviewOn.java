package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "version", propagate = false)
public record ReviewOn(
        @JsonProperty(required = true) List<String> events,
        @JsonProperty(required = true) Map<String, Set<String>> state)
        implements ClosedPracticeInput {
    /** A review of these has nothing new to read, or the work is gone. */
    private static final Set<EventType> NOT_OFFERED =
            Set.of(EventType.REVIEW_REQUESTED, EventType.REQUEST_REMOVED, EventType.REMOVED);

    private static final Set<EventType> RECOMMENDED = Set.of(
            EventType.OPENED,
            EventType.PUBLISHED,
            EventType.READY_FOR_REVIEW,
            EventType.NEW_VERSION,
            EventType.SETTLED);

    public ReviewOn {
        if (events.size() > 100 || events.size() != Set.copyOf(events).size()) {
            throw new InvalidInputException("Choose each event once.");
        }
        events = events.stream().sorted(Comparator.naturalOrder()).toList();
        Map<String, Set<String>> copy = new TreeMap<>();
        state.forEach((key, values) -> {
            if (key.isBlank()
                    || values.isEmpty()
                    || values.size() > 100
                    || values.stream().anyMatch(value -> value.isBlank() || value.length() > 200))
                throw new InvalidInputException(
                        "Use nonempty review state dimensions and distinct supported" + " values.");
            copy.put(key, Collections.unmodifiableSet(new TreeSet<>(values)));
        });
        state = Collections.unmodifiableMap(copy);
    }

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static ReviewOn fromJson(
            @JsonProperty(value = "events", required = true) List<String> events,
            @JsonProperty(value = "state", required = true) Map<String, List<String>> state) {
        var sets = new TreeMap<String, Set<String>>();
        state.forEach((key, values) -> {
            if (values.size() != Set.copyOf(values).size())
                throw new InvalidInputException("Choose each review state value once.");
            sets.put(key, Set.copyOf(values));
        });
        return new ReviewOn(events, sets);
    }

    /** True for an event that a practice can choose for its reviews. */
    static boolean offers(EventType event) {
        return !event.ours() && !NOT_OFFERED.contains(event);
    }

    static boolean recommends(EventType event) {
        return RECOMMENDED.contains(event);
    }
}
