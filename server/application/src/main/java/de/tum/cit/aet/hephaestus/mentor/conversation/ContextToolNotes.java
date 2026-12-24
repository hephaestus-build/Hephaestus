package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A context tool's result holds a note that the server writes, never the tool's output (ADR 0154). The server writes
 * the note whatever the agent sent, so no release of the agent can store output, also during a rolling upgrade.
 */
final class ContextToolNotes {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** The most code points of a path or command that a note repeats. */
    private static final int ARGUMENT_CODE_POINTS = 200;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(
                    "EEE yyyy-MM-dd HH:mm 'UTC'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    /** What a replacement holds once stored: the path renders its target's note in its place. */
    static final String STORED_REPLACEMENT = "[This result is from an earlier turn.]";

    private ContextToolNotes() {}

    /**
     * The entries that an attempt appended, as the ledger stores them. Each context-tool result keeps only its call,
     * its time and whether it failed, with its note as the content. Each replacement that a {@code context_edit} holds
     * keeps no text of the agent's: a replacement can stand in for a result. A null replacement stays null.
     *
     * <p>A summary after the question can quote what a tool returned in this turn, so it is left out. A summary before
     * the question read only stored entries, and stays. The usage of an answer after a summary that is left out counted
     * the shortened conversation. Pi would trust that count and not shorten the longer path that the next turn
     * replays, so it is stored as zero.
     */
    static List<JsonNode> stored(List<JsonNode> appended) {
        List<JsonNode> stored = new ArrayList<>(appended.size());
        Map<String, JsonNode> calls = Map.of();
        boolean asked = false;
        boolean shortened = false;
        for (JsonNode entry : appended) {
            ConversationEntry.Kind kind = ConversationPiEntries.kind(entry);
            if (kind == ConversationEntry.Kind.USER) asked = true;
            if (asked && kind == ConversationEntry.Kind.SUMMARY) {
                shortened = true;
                continue;
            }
            if (isAssistant(entry)) calls = callsOf(entry);
            if (isContextResult(entry)) {
                stored.add(withNote(entry, calls));
            } else if (isReplacingEdit(entry)) {
                stored.add(withReplacement(entry, STORED_REPLACEMENT));
            } else if (shortened && isAssistant(entry) && entry.path("message").has("usage")) {
                stored.add(withoutUsage((ObjectNode) entry));
            } else {
                stored.add(entry);
            }
        }
        return stored;
    }

    /**
     * The path that a turn replays, with each context-tool result as its note, as {@link #stored} writes it. A row
     * stored before the server wrote notes holds the tool's output, and no model reads that output again. A
     * replacement of a result in the path holds that result's note. Each note derives from stored rows only, so the
     * bytes of a path stay the same between turns. A redacted row stays as the redaction left it, and so does a
     * replacement of it.
     *
     * @param redacted the Pi ids of the redacted rows in the path
     */
    static List<ObjectNode> rendered(List<ObjectNode> path, Set<String> redacted) {
        Map<String, JsonNode> calls = Map.of();
        Map<String, String> shown = new HashMap<>();
        boolean readInTurn = false;
        List<ObjectNode> rendered = new ArrayList<>(path.size());
        for (ObjectNode entry : path) {
            String role = entry.path("message").path("role").asString("");
            if ("user".equals(role)) readInTurn = false;
            if (isAssistant(entry)) calls = callsOf(entry);
            if (isContextResult(entry)) {
                readInTurn = true;
                ObjectNode result = redacted.contains(entry.path("id").asString()) ? entry : withNote(entry, calls);
                shown.put(entry.path("id").asString(), noteText(result));
                rendered.add(result);
            } else if (isReplacingEdit(entry)
                    && shown.containsKey(entry.path("targetId").asString())) {
                rendered.add(
                        withReplacement(entry, shown.get(entry.path("targetId").asString())));
            } else if (readInTurn && isAssistant(entry) && entry.path("message").has("usage")) {
                rendered.add(withoutUsage(entry));
            } else {
                rendered.add(entry);
            }
        }
        return rendered;
    }

    /**
     * The message with each count of its usage set to zero, because its usage counted another path than the next turn
     * replays. Where the path now shows notes for the outputs that it counted, Pi would trust that count: it would
     * compact a short path, find nothing to compact, and fail the turn. Pi skips a zero usage and estimates the path
     * instead. A model provider never reads the usage. An answer that stopped at the output limit replays as stopped,
     * so Pi keeps it in the path.
     */
    private static ObjectNode withoutUsage(ObjectNode entry) {
        ObjectNode rebuilt = entry.deepCopy();
        ObjectNode message = (ObjectNode) rebuilt.path("message");
        zeroed(message.path("usage"));
        // Pi drops a stored answer that stopped at the output limit when its output count is below the limit, as a
        // zero count is, so the answer replays as complete. A model provider never reads the stop reason.
        if ("length".equals(message.path("stopReason").asString(""))) message.put("stopReason", "stop");
        return rebuilt;
    }

    private static void zeroed(JsonNode node) {
        if (!(node instanceof ObjectNode object)) return;
        List<String> names = new ArrayList<>();
        object.propertyNames().forEach(names::add);
        for (String name : names) {
            JsonNode value = object.get(name);
            if (value.isNumber()) object.put(name, 0);
            else zeroed(value);
        }
    }

    /** The note that stands for a result: what was read or run, and when, never what it returned. */
    static String note(String toolName, @Nullable JsonNode arguments, @Nullable String time) {
        String at = time == null ? "an earlier time" : time;
        String path = argument(arguments, "path");
        return switch (toolName) {
            case "bash" ->
                "[bash `" + argument(arguments, "command") + "`, run at " + at
                        + ". This result is from an earlier turn and may be out of date; run it again for current data.]";
            case "load_context" ->
                "[load_context " + (path.isEmpty() ? "an earlier path" : path) + ", loaded at " + at
                        + ". Each turn has a new context folder: load it again before you read the repository.]";
            case "fetch_context" ->
                "[fetch_context, run at " + at
                        + ". This result is from an earlier turn; read the context folder for current data.]";
            default ->
                "[read " + (path.isEmpty() ? "an earlier path" : path) + ", read at " + at
                        + ". This result is from an earlier turn and may be out of date; read it again for current data.]";
        };
    }

    static boolean isContextResult(JsonNode entry) {
        JsonNode message = entry.path("message");
        return "message".equals(entry.path("type").asString(""))
                && "toolResult".equals(message.path("role").asString(""))
                && ConversationPiEntries.COPYING_TOOLS.contains(
                        message.path("toolName").asString(""));
    }

    /**
     * The result rebuilt from the fields that Pi replays: its call, its time, whether it failed and an optional
     * numeric duration. Its {@code details}, any field a later agent adds, and its output are not kept.
     */
    private static ObjectNode withNote(JsonNode entry, Map<String, JsonNode> calls) {
        ObjectNode rebuilt = ((ObjectNode) entry).deepCopy();
        JsonNode original = entry.path("message");
        String toolName = original.path("toolName").asString("");
        String callId = original.path("toolCallId").asString("");
        Instant at = time(original, entry);
        ObjectNode message = NODES.objectNode()
                .put("role", "toolResult")
                .put("toolCallId", callId)
                .put("toolName", toolName);
        message.putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", note(toolName, calls.get(callId), at == null ? null : TIME.format(at)));
        message.put("isError", original.path("isError").asBoolean(false));
        if (at != null) message.put("timestamp", at.toEpochMilli());
        if (original.path("durationMs").isNumber()) message.set("durationMs", original.get("durationMs"));
        rebuilt.set("message", message);
        return rebuilt;
    }

    private static ObjectNode withReplacement(JsonNode edit, String text) {
        ObjectNode rebuilt = ((ObjectNode) edit).deepCopy();
        ObjectNode replacement = NODES.objectNode();
        replacement.putArray("content").addObject().put("type", "text").put("text", text);
        rebuilt.set("replacement", replacement);
        return rebuilt;
    }

    private static boolean isAssistant(JsonNode entry) {
        return "message".equals(entry.path("type").asString(""))
                && "assistant".equals(entry.path("message").path("role").asString(""));
    }

    private static boolean isReplacingEdit(JsonNode entry) {
        return "context_edit".equals(entry.path("type").asString(""))
                && entry.path("replacement").isObject();
    }

    /**
     * The arguments of each call in the assistant message, by call id. A call id that the message names twice has no
     * arguments, so its result gets the note of an unknown call.
     */
    private static Map<String, JsonNode> callsOf(JsonNode assistant) {
        Map<String, JsonNode> calls = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (JsonNode block : assistant.path("message").path("content")) {
            if (!"toolCall".equals(block.path("type").asString(""))) continue;
            String id = block.path("id").asString("");
            counts.merge(id, 1, Integer::sum);
            calls.put(id, block.path("arguments"));
        }
        counts.forEach((id, count) -> {
            if (count > 1) calls.remove(id);
        });
        return calls;
    }

    private static String argument(@Nullable JsonNode arguments, String name) {
        if (arguments == null || !arguments.path(name).isString()) return "";
        String value = arguments.path(name).asString().strip();
        if (value.codePointCount(0, value.length()) <= ARGUMENT_CODE_POINTS) return value;
        return value.substring(0, value.offsetByCodePoints(0, ARGUMENT_CODE_POINTS)) + "…";
    }

    /** The result's time, or its entry's when the result names none. */
    private static @Nullable Instant time(JsonNode message, JsonNode entry) {
        if (message.path("timestamp").isNumber())
            return Instant.ofEpochMilli(message.path("timestamp").asLong());
        try {
            return Instant.parse(entry.path("timestamp").asString(""));
        } catch (DateTimeParseException unparsable) {
            return null;
        }
    }

    private static String noteText(ObjectNode result) {
        return result.path("message").path("content").path(0).path("text").asString("");
    }
}
