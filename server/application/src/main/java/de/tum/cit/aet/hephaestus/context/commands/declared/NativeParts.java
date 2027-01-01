package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The native id of an action that wrote more than one text with one call. Each text is a part with a name and the
 * tool's own reference. A part without a reference was not posted.
 */
public record NativeParts(List<Part> parts) {
    private static final String PREFIX = "parts ";
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9]*");

    /** @param ref how the tool names the text; null when the tool proved that it does not have it */
    public record Part(String name, @Nullable String ref) {
        public Part {
            if (!NAME.matcher(name).matches()
                    || (ref != null && (ref.isEmpty() || ref.chars().anyMatch(Character::isWhitespace))))
                throw new IllegalArgumentException("Invalid part of an action");
        }
    }

    public NativeParts {
        parts = List.copyOf(parts);
        if (parts.isEmpty()) throw new IllegalArgumentException("An action with parts has at least one");
    }

    /** Empty for the native id of an action that wrote one text. */
    public static Optional<NativeParts> of(@Nullable String nativeId) {
        if (nativeId == null || !nativeId.startsWith(PREFIX)) return Optional.empty();
        List<Part> parts = new ArrayList<>();
        for (String part : nativeId.substring(PREFIX.length()).split(" ", -1)) {
            // A reference can hold the separator, a name cannot.
            int end = part.indexOf('=');
            if (end < 0) throw new IllegalArgumentException("Invalid native id of an action with parts");
            String ref = part.substring(end + 1);
            parts.add(new Part(part.substring(0, end), ref.isEmpty() ? null : ref));
        }
        return Optional.of(new NativeParts(parts));
    }

    public String nativeId() {
        return parts.stream()
                .map(part -> part.name() + "=" + (part.ref() == null ? "" : part.ref()))
                .collect(Collectors.joining(" ", PREFIX, ""));
    }

    /** The parts that the tool has. */
    public List<Part> posted() {
        return parts.stream().filter(part -> part.ref() != null).toList();
    }

    /** The names of the parts that the tool proved not to have. */
    public List<String> missing() {
        return parts.stream().filter(part -> part.ref() == null).map(Part::name).toList();
    }

    /** The posted part with this name. */
    public Optional<Part> posted(String name) {
        return posted().stream().filter(part -> part.name().equals(name)).findFirst();
    }

    /** What stays after these parts are taken away; empty when the tool has nothing left of the action. */
    Optional<NativeParts> without(Collection<Part> removed) {
        var gone = new HashSet<>(
                removed.stream().map(part -> Objects.requireNonNull(part.ref())).toList());
        var left = parts.stream()
                .filter(part -> part.ref() == null || !gone.contains(part.ref()))
                .toList();
        return left.stream().allMatch(part -> part.ref() == null)
                ? Optional.empty()
                : Optional.of(new NativeParts(left));
    }
}
