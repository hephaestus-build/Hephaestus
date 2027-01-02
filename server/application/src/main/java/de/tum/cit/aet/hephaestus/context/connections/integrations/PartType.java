package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.google.errorprone.annotations.Immutable;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The type of what can be read inside an item. A part is one thing, never a list. {@link Common} is the one list of the
 * common names. A type that only one tool has keeps the name of the tool: {@code <tool>.<name>}. An integration
 * declares in {@link ItemParts.Kind#parts()} which types a kind of item has.
 */
@Immutable
@NamedInterface(name = "integrations", propagate = false)
public record PartType(@JsonValue String wire) {
    /** The names that two tools or more have. */
    @NamedInterface(name = "integrations", propagate = false)
    public enum Common {
        /** The main text of an item. */
        TEXT,
        /** A comment, a note or a message. */
        COMMENT,
        /**
         * A thread of comments where the tool keeps it, with its state and the place that it is about. Where a tool has
         * only a first comment and its replies, there is no such part, and the thread has the key of that comment.
         */
        THREAD,
        /** A submitted review. */
        REVIEW,
        COMMIT,
        /** One file with its change. */
        CHANGED_FILE,
        /** A file in the repository at a commit. */
        FILE,
        ATTACHMENT,
        /** One CI job or status with its failed tests. */
        CI_JOB,
        /** A node of a design: a page, a frame, a section, a sticky note. */
        NODE;

        private final PartType type = new PartType(name().toLowerCase(Locale.ROOT));

        public PartType type() {
            return type;
        }
    }

    public static final PartType TEXT = Common.TEXT.type;
    public static final PartType COMMENT = Common.COMMENT.type;
    public static final PartType THREAD = Common.THREAD.type;
    public static final PartType REVIEW = Common.REVIEW.type;
    public static final PartType COMMIT = Common.COMMIT.type;
    public static final PartType CHANGED_FILE = Common.CHANGED_FILE.type;
    public static final PartType FILE = Common.FILE.type;
    public static final PartType ATTACHMENT = Common.ATTACHMENT.type;
    public static final PartType CI_JOB = Common.CI_JOB.type;
    public static final PartType NODE = Common.NODE.type;

    public PartType {
        if (wire.length() > 64 || !wire.matches("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)?"))
            throw new IllegalArgumentException("Invalid part type");
    }

    /** A common name, or the name of a tool with its own name for the type. */
    @JsonCreator
    public static PartType of(String wire) {
        return find(wire).orElseThrow(() -> new IllegalArgumentException("Unknown part type"));
    }

    public static Optional<PartType> find(String wire) {
        for (var common : Common.values()) if (common.type.wire.equals(wire)) return Optional.of(common.type);
        return wire.length() <= 64 && wire.matches("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*")
                ? Optional.of(new PartType(wire))
                : Optional.empty();
    }

    /** The common name, for a switch. Null for a type that only one tool has. */
    public @Nullable Common common() {
        for (var common : Common.values()) if (common.type.equals(this)) return common;
        return null;
    }

    @Override
    public String toString() {
        return wire;
    }
}
