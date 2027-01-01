package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * One text on a place in the files of a work: a line, a range of lines or a whole file. A session gives a list of them
 * as the JSON text of one {@link ActionDeclaration.Input.Type#NOTES} input.
 *
 * @param path the file, from the root of the repository
 * @param start the first line of a range; null for one line or a file
 * @param line the line, or the last line of a range; null for a note on the file
 * @param side which version of the file counts the lines; null for a note on the file
 */
public record ActionNote(
        String path,
        @Nullable Integer start,
        @Nullable Integer line,
        @Nullable Side side,
        String text) {
    public static final int MOST = 30;
    public static final int MAX_TEXT_LENGTH = 2_000;
    static final int MAX_PATH_LENGTH = 1_024;
    private static final Set<String> FIELDS = Set.of("path", "start", "line", "side", "text");

    public enum Side {
        OLD,
        NEW
    }

    /** @throws Malformed with the reason, in words for the caller */
    @SuppressWarnings("PMD.PreserveStackTrace") // The parser's message quotes the text of the session.
    public static List<ActionNote> read(ObjectMapper mapper, String json) {
        JsonNode list;
        try {
            list = mapper.readTree(json);
        } catch (JacksonException e) {
            throw new Malformed("The notes are not valid JSON.");
        }
        if (!list.isArray() || list.isEmpty()) throw new Malformed("The notes are not a list with at least one note.");
        if (list.size() > MOST) throw new Malformed("The list has more than " + MOST + " notes.");
        List<ActionNote> notes = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) notes.add(note(list.get(i), "Note " + (i + 1)));
        return List.copyOf(notes);
    }

    private static ActionNote note(JsonNode note, String name) {
        if (!note.isObject()) throw new Malformed(name + " is not an object.");
        for (String field : note.propertyNames())
            if (!FIELDS.contains(field)) throw new Malformed(name + " has an unknown field.");
        String path = text(note, "path", MAX_PATH_LENGTH, name);
        String text = text(note, "text", MAX_TEXT_LENGTH, name);
        if (path == null || text == null) throw new Malformed(name + " needs a path and a text.");
        if (path.chars().anyMatch(Character::isISOControl)) throw new Malformed(name + " has an invalid path.");
        Integer line = line(note, "line", name);
        Integer start = line(note, "start", name);
        String side = text(note, "side", 3, name);
        if (line == null ? start != null || side != null : side == null)
            throw new Malformed(name + " needs line and side together, or neither of them.");
        if (line != null && start != null && start > line) throw new Malformed(name + " starts after its last line.");
        if (side != null && !side.equals("OLD") && !side.equals("NEW"))
            throw new Malformed(name + " has a side other than OLD and NEW.");
        return new ActionNote(path, start, line, side == null ? null : Side.valueOf(side), text);
    }

    private static @Nullable String text(JsonNode note, String field, int most, String name) {
        JsonNode value = note.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isString() || value.stringValue().isBlank())
            throw new Malformed(name + " has an invalid " + field + ".");
        if (value.stringValue().length() > most) throw new Malformed(name + " has a too long " + field + ".");
        return value.stringValue();
    }

    private static @Nullable Integer line(JsonNode note, String field, String name) {
        JsonNode value = note.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0)
            throw new Malformed(name + " has an invalid " + field + ".");
        return value.intValue();
    }

    /** The notes break a rule. The message never repeats what they hold. */
    public static final class Malformed extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        Malformed(String reason) {
            super(reason);
        }

        public String reason() {
            return String.valueOf(getMessage());
        }
    }
}
