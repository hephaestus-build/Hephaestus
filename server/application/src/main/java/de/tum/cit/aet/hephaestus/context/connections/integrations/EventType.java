package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.google.errorprone.annotations.Immutable;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.modulith.NamedInterface;

/**
 * What can happen to an item. The constants are the one list of the common names. An event that only one tool has keeps
 * the name of the tool: {@code <tool>.<name>}. The item says which tool an event comes from, so a common name does not.
 */
@Immutable
@NamedInterface(name = "integrations", propagate = false)
public record EventType(@JsonValue String wire) implements Comparable<EventType> {
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)?");

    public static final EventType OPENED = new EventType("opened");

    /** A document for the first time, in place of opened. */
    public static final EventType PUBLISHED = new EventType("published");

    public static final EventType READY_FOR_REVIEW = new EventType("ready_for_review");
    public static final EventType RETURNED_TO_DRAFT = new EventType("returned_to_draft");

    /** Fields of the item, and not the content that its version names. */
    public static final EventType EDITED = new EventType("edited");

    public static final EventType NEW_VERSION = new EventType("new_version");
    public static final EventType REVIEW_REQUESTED = new EventType("review_requested");
    public static final EventType REQUEST_REMOVED = new EventType("request_removed");
    public static final EventType REVIEW_SUBMITTED = new EventType("review_submitted");
    public static final EventType REVIEW_DISMISSED = new EventType("review_dismissed");

    /** Every CI job of the version ended. */
    public static final EventType CI_COMPLETED = new EventType("ci_completed");

    /** A thread without a new message for some time. */
    public static final EventType SETTLED = new EventType("settled");

    public static final EventType MERGED = new EventType("merged");
    public static final EventType CLOSED = new EventType("closed");
    public static final EventType REOPENED = new EventType("reopened");
    public static final EventType ARCHIVED = new EventType("archived");
    public static final EventType REMOVED = new EventType("removed");

    public static final EventType COMMENT_ADDED = new EventType("comment_added");
    public static final EventType COMMENT_EDITED = new EventType("comment_edited");
    public static final EventType COMMENT_REMOVED = new EventType("comment_removed");

    private static final String OURS = "hephaestus.";

    /** The version moved, and the tool did not say which fields did. */
    public static final EventType UNKNOWN_CHANGE = new EventType(OURS + "unknown_change");

    /**
     * The follow-up of a review that ended owing practices. It selects no practice itself, so its readiness edge
     * measures only the carried ones.
     */
    public static final EventType CARRIED = new EventType(OURS + "carried");

    /**
     * The words of an issue that this pull request closes changed. The tool sent nothing about the pull request, so
     * Reviews records this. It starts the Workflows that read the relation.
     */
    public static final EventType CLOSED_ISSUE_EDITED = new EventType(OURS + "closed_issue_edited");

    private static final List<EventType> COMMON = List.of(
            OPENED,
            PUBLISHED,
            READY_FOR_REVIEW,
            RETURNED_TO_DRAFT,
            EDITED,
            NEW_VERSION,
            REVIEW_REQUESTED,
            REQUEST_REMOVED,
            REVIEW_SUBMITTED,
            REVIEW_DISMISSED,
            CI_COMPLETED,
            SETTLED,
            MERGED,
            CLOSED,
            REOPENED,
            ARCHIVED,
            REMOVED,
            COMMENT_ADDED,
            COMMENT_EDITED,
            COMMENT_REMOVED);

    public EventType {
        if (wire.length() > 64 || !NAME.matcher(wire).matches())
            throw new IllegalArgumentException("Invalid event type");
    }

    /** A common name, or the name of a tool with its own name for the event. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static EventType of(String wire) {
        return find(wire).orElseThrow(() -> new IllegalArgumentException("Unknown event type"));
    }

    public static Optional<EventType> find(String wire) {
        if (wire.length() > 64 || !NAME.matcher(wire).matches()) return Optional.empty();
        var type = new EventType(wire);
        return wire.indexOf('.') > 0 || COMMON.contains(type) ? Optional.of(type) : Optional.empty();
    }

    /** The common events in the order of the list, and then the events of one tool by name. */
    @Override
    public int compareTo(EventType other) {
        int order = Integer.compare(rank(), other.rank());
        return order != 0 ? order : wire.compareTo(other.wire);
    }

    private int rank() {
        int place = COMMON.indexOf(this);
        return place < 0 ? COMMON.size() : place;
    }

    /** True for a record of Hephaestus that no tool reports. */
    public boolean ours() {
        return wire.startsWith(OURS);
    }

    @Override
    public String toString() {
        return wire;
    }
}
