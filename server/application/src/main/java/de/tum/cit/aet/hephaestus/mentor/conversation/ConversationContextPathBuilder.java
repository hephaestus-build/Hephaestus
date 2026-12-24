package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the Pi session path that the turn driver seeds a session with ({@code SessionManager.inMemory}). It is rebuilt
 * from rows for every turn and is the provider's cached prompt prefix, so identical rows must give identical bytes.
 * Entries are grouped by turn, so a follow-up asked while a turn ran follows that turn's answer, and an entry written
 * outside a turn never splits a tool call from its result. {@code docs/contributor/unified-pi-runtime.mdx} § The path
 * has the order, the range and the markers.
 *
 * <p>The path leaves out every entry whose sources are unknown ({@link ConversationEntryRepository#UNPROVEN}), and it
 * binds each entry that it releases, with the question, to the basis of the turn's attempt ({@link ConversationBasis}).
 *
 * <p>A turn reads only the entries of the surfaces it can read ({@link ConversationTurn.Surface#readable}), and only the
 * summaries written on its own surface: a Slack turn's summary covers only Slack entries, and Pi starts the session at
 * the newest summary in the path.
 */
@Component
@RequiredArgsConstructor
public class ConversationContextPathBuilder {

    static final String STOPPED_MARKER = "[stopped by the developer]";
    static final String FAILED_MARKER = "[no answer: the turn failed]";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final DateTimeFormatter PREFIX_TIME =
            DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm", Locale.ENGLISH);

    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationBasis basis;
    private final SurfaceRemovals removals;

    /**
     * What a host needs to run a turn: the path through everything before the turn, and the turn's question
     * rendered as the prompt. The live session then appends the entries that later path rebuilds read.
     */
    public record TurnContext(UUID sessionId, List<ObjectNode> entries, UUID questionEntryId, String prompt) {
        /** Whether a summary stands for older messages, which the path then does not hold. */
        public boolean holdsASummary() {
            return entries.stream()
                    .anyMatch(entry -> "compaction".equals(entry.path("type").asString("")));
        }
    }

    record Coverage(@Nullable Long fromSeq, @Nullable Long toSeq) {}

    /** One entry without its payload: enough to order, select and mark the path. */
    record Head(
            UUID id,
            UUID conversationId,
            long seq,
            ConversationEntry.Kind kind,
            ConversationEntry.Surface surface,
            @Nullable UUID turnId,
            String piId,
            @Nullable String firstKeptEntryId,
            boolean omitted) {

        Object group() {
            UUID turn = turnId;
            return turn != null ? turn : id;
        }
    }

    /**
     * Reads under a shared lock of the main conversation row, so no redaction of the tree runs meanwhile, and binds what
     * it releases to the basis of the turn's attempt before it commits. A turn that has not started has no attempt, so
     * nothing reads its path but a check.
     */
    @Transactional
    public TurnContext forTurn(long workspaceId, UUID turnId, ZoneId zone) {
        ConversationTurn turn = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ConversationTurn", turnId.toString()));
        Conversation conversation = conversation(workspaceId, turn.getConversationId());
        conversations.shareByIdAndWorkspaceId(conversation.rootId(), workspaceId);
        Set<ConversationEntry.Surface> readable = turn.getSurface().readable();
        ConversationEntry.Surface own = turn.getSurface().entrySurface();
        List<Head> before = new ArrayList<>();
        for (Head head : visible(conversation)) {
            if (!readable.contains(head.surface())
                    || (head.kind() == ConversationEntry.Kind.SUMMARY && head.surface() != own)) {
                continue;
            }
            if (turnId.equals(head.turnId())) {
                break;
            }
            before.add(head);
        }
        ConversationEntry question = entries.findStimulus(turn.getWorkspaceId(), turn.getId());
        if (question.isRedacted()) {
            throw new IllegalStateException("The question of conversation turn " + turnId + " was deleted");
        }
        List<UUID> released = new ArrayList<>();
        List<ObjectNode> path = render(workspaceId, fromNewestSummary(before), zone, released);
        released.add(question.getId());
        UUID attemptBasis = turn.getBasisId();
        if (attemptBasis != null) {
            basis.bind(workspaceId, attemptBasis, released);
        }
        return new TurnContext(conversation.getId(), path, question.getId(), userText(question, zone));
    }

    /** Which of the conversation's own entries a summary that keeps {@code firstKeptEntryId} replaces. */
    Coverage coverage(Conversation conversation, @Nullable String firstKeptEntryId) {
        List<Head> visible = visible(conversation);
        int firstKept = indexOf(visible, firstKeptEntryId);
        Long from = null;
        Long to = null;
        for (Head head : visible.subList(0, firstKept < 0 ? visible.size() : firstKept)) {
            if (head.conversationId().equals(conversation.getId())) {
                from = from == null ? head.seq() : Math.min(from, head.seq());
                to = to == null ? head.seq() : Math.max(to, head.seq());
            }
        }
        return new Coverage(from, to);
    }

    /** The prompt text of a question: its prefix, then the developer's words. */
    static String userText(ConversationEntry entry, ZoneId zone) {
        return prefix(entry.getCreatedAt(), entry.getSurface(), zone) + " " + entry.getText();
    }

    static String prefix(Instant createdAt, ConversationEntry.Surface surface, ZoneId zone) {
        String where = switch (surface) {
            case APP -> "app";
            case SLACK -> "Slack";
            case SYSTEM -> "Hephaestus";
        };
        return "[" + time(createdAt, zone) + " · " + where + "]";
    }

    /** A point in time as Hephaestus reads it, e.g. {@code Thu 2026-10-08 09:12 Europe/Berlin}. */
    static String time(Instant instant, ZoneId zone) {
        return PREFIX_TIME.format(instant.atZone(zone)) + " " + zone.getId();
    }

    private Conversation conversation(long workspaceId, UUID conversationId) {
        return conversations
                .findByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
    }

    /** Every entry the conversation can see, in path order, including those the path omits. */
    private List<Head> visible(Conversation conversation) {
        UUID parentConversation = conversation.getParentConversationId();
        UUID parentEntry = conversation.getParentEntryId();
        if (parentConversation == null || parentEntry == null) {
            return grouped(heads(conversation.getWorkspaceId(), conversation.getId()));
        }
        List<Head> main = grouped(heads(conversation.getWorkspaceId(), parentConversation));
        List<Head> path = new ArrayList<>();
        for (Head head : main) {
            path.add(head);
            if (head.id().equals(parentEntry)) {
                break;
            }
        }
        path.addAll(grouped(heads(conversation.getWorkspaceId(), conversation.getId())));
        return path;
    }

    private List<Head> heads(long workspaceId, UUID conversationId) {
        return entries
                .findHeadsByWorkspaceIdAndConversationId(
                        workspaceId,
                        conversationId,
                        removals.removedAt(workspaceId).orElse(null))
                .stream()
                .map(row -> {
                    String piId = row.getPiId();
                    return new Head(
                            row.getId(),
                            row.getConversationId(),
                            row.getSeq(),
                            ConversationEntry.Kind.valueOf(row.getKind()),
                            ConversationEntry.Surface.valueOf(row.getSurface()),
                            row.getTurnId(),
                            piId != null ? piId : row.getId().toString(),
                            row.getFirstKept(),
                            Boolean.TRUE.equals(row.getOmitted()));
                })
                .toList();
    }

    /** Groups a conversation's entries (in sequence order) by turn; groups keep the order of their first entry. */
    private static List<Head> grouped(List<Head> bySeq) {
        Map<Object, List<Head>> groups = new LinkedHashMap<>();
        for (Head head : bySeq) {
            groups.computeIfAbsent(head.group(), key -> new ArrayList<>()).add(head);
        }
        return groups.values().stream().flatMap(List::stream).toList();
    }

    /**
     * The heads the path renders, without omitted ones, and the summary that starts it.
     *
     * @param summaryId the newest valid summary, when the path starts at its first kept entry
     */
    private record Selection(List<Head> heads, @Nullable UUID summaryId) {}

    /** From the newest valid summary's first kept entry on, without omitted heads. */
    private static Selection fromNewestSummary(List<Head> visible) {
        for (int i = visible.size() - 1; i >= 0; i--) {
            Head head = visible.get(i);
            if (head.kind() == ConversationEntry.Kind.SUMMARY && !head.omitted()) {
                int firstKept = indexOf(visible.subList(0, i + 1), head.firstKeptEntryId());
                if (firstKept >= 0) {
                    return new Selection(shown(visible.subList(firstKept, visible.size())), head.id());
                }
                break;
            }
        }
        return new Selection(shown(visible), null);
    }

    private static List<Head> shown(List<Head> heads) {
        return heads.stream().filter(head -> !head.omitted()).toList();
    }

    private static int indexOf(List<Head> heads, @Nullable String piId) {
        if (piId == null) {
            return -1;
        }
        for (int i = 0; i < heads.size(); i++) {
            if (heads.get(i).piId().equals(piId)) {
                return i;
            }
        }
        return -1;
    }

    /** @param released collects the id of each entry that the path renders */
    private List<ObjectNode> render(long workspaceId, Selection selection, ZoneId zone, List<UUID> released) {
        List<Head> selected = selection.heads();
        if (selected.isEmpty()) {
            return List.of();
        }
        Map<UUID, ConversationEntry> rows =
                entries
                        .findByWorkspaceIdAndIdIn(
                                workspaceId, selected.stream().map(Head::id).toList())
                        .stream()
                        .collect(Collectors.toMap(ConversationEntry::getId, Function.identity()));
        Map<UUID, ConversationTurn.Status> statuses = new HashMap<>();
        List<UUID> turnIds = selected.stream()
                .map(Head::turnId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (!turnIds.isEmpty()) {
            for (ConversationTurnRepository.TurnStatus turn :
                    turns.findStatusesByWorkspaceIdAndIdIn(workspaceId, turnIds)) {
                statuses.put(turn.getId(), turn.getStatus());
            }
        }
        Map<UUID, UUID> answers = lastAnswers(selected);

        List<ObjectNode> path = new ArrayList<>(selected.size());
        Set<String> redacted = new HashSet<>();
        String parentId = null;
        for (Head head : selected) {
            ConversationEntry entry = Objects.requireNonNull(rows.get(head.id()));
            if (entry.getKind() == ConversationEntry.Kind.DIGEST
                    && entry.getTurnId() != null
                    && statuses.get(entry.getTurnId()) != ConversationTurn.Status.DONE) continue;
            ObjectNode rendered = renderEntry(entry, head.piId(), parentId, zone);
            if (rendered == null) {
                continue;
            }
            String marker = marker(entry, statuses, answers);
            if (marker != null) {
                if (STOPPED_MARKER.equals(marker)) {
                    keepCutOffAnswer(rendered.path("message"));
                }
                appendText(rendered.path("message"), marker);
            }
            if (!withoutReasoning(rendered.path("message"))) {
                continue;
            }
            if (head.id().equals(selection.summaryId())) {
                // Pi keeps the entries from the one this names; an erased question there is not in the path.
                rendered.put(
                        "firstKeptEntryId",
                        (path.isEmpty() ? rendered : path.getFirst()).path("id").asString());
            }
            rendered.put("parentId", parentId);
            if (entry.isRedacted()) redacted.add(rendered.path("id").asString());
            path.add(rendered);
            released.add(entry.getId());
            parentId = rendered.path("id").asString();
        }
        return ContextToolNotes.rendered(path, redacted);
    }

    /** The last answer entry of each turn in the path. */
    private static Map<UUID, UUID> lastAnswers(List<Head> selected) {
        Map<UUID, UUID> last = new HashMap<>();
        for (Head head : selected) {
            UUID turn = head.turnId();
            if (turn != null && head.kind() == ConversationEntry.Kind.ANSWER) {
                last.put(turn, head.id());
            }
        }
        return last;
    }

    /**
     * A failed turn marks its question. A stopped turn marks its last answer entry, or its question when it was
     * stopped before Hephaestus wrote anything.
     */
    private static @Nullable String marker(
            ConversationEntry entry, Map<UUID, ConversationTurn.Status> statuses, Map<UUID, UUID> answers) {
        UUID turn = entry.getTurnId();
        if (turn == null) {
            return null;
        }
        boolean question = entry.getKind() == ConversationEntry.Kind.USER;
        ConversationTurn.Status status = statuses.get(turn);
        if (status == ConversationTurn.Status.FAILED && question) {
            return FAILED_MARKER;
        }
        UUID answer = answers.get(turn);
        boolean marked = answer == null ? question : entry.getId().equals(answer);
        return status == ConversationTurn.Status.STOPPED && marked ? STOPPED_MARKER : null;
    }

    private static @Nullable ObjectNode renderEntry(
            ConversationEntry entry, String piId, @Nullable String parentId, ZoneId zone) {
        JsonNode payload = entry.getPayload();
        boolean question =
                entry.getKind() == ConversationEntry.Kind.USER || entry.getKind() == ConversationEntry.Kind.DIGEST;
        if (question) {
            ObjectNode rendered;
            if (payload != null && payload.isObject() && entry.getKind() == ConversationEntry.Kind.USER) {
                rendered = ((ObjectNode) payload).deepCopy();
                if (entry.getEditedAt() != null) {
                    ((ObjectNode) rendered.path("message")).put("content", userText(entry, zone));
                }
            } else {
                rendered = NODES.objectNode()
                        .put("type", "message")
                        .put("id", piId)
                        .put("parentId", parentId)
                        .put("timestamp", entry.getCreatedAt().toString());
                rendered.putObject("message")
                        .put("role", "user")
                        .put("content", userText(entry, zone))
                        .put("timestamp", entry.getCreatedAt().toEpochMilli());
            }
            return rendered;
        }
        return payload != null && payload.isObject() ? ((ObjectNode) payload).deepCopy() : null;
    }

    /**
     * Leaves the model's reasoning out of the path: no later turn needs it, and the person never read it. A turn keeps its
     * own reasoning in Pi's session while it calls tools, and the path holds only the turns before it. A message that held
     * nothing else is left out.
     *
     * <p>The OpenAI Responses API rejects an item id ({@code fc_…} after the {@code |} of a tool call id, {@code msg_…} in
     * a text signature) whose paired reasoning item is missing, so those ids leave with the reasoning. A tool result keeps
     * the call id it answers. The text signature keeps its phase, and Pi then names the message itself.
     *
     * @return whether the message still holds content
     */
    private static boolean withoutReasoning(JsonNode message) {
        if (!(message instanceof ObjectNode object)) {
            return true;
        }
        String role = object.path("role").asString("");
        if ("toolResult".equals(role)) {
            if (object.path("toolCallId").isString()) {
                object.put("toolCallId", callId(object.path("toolCallId").asString()));
            }
            return true;
        }
        if (!"assistant".equals(role) || !(object.path("content") instanceof ArrayNode blocks)) {
            return true;
        }
        ArrayNode kept = NODES.arrayNode();
        for (JsonNode block : blocks) {
            if (!(block instanceof ObjectNode part)) {
                kept.add(block);
                continue;
            }
            switch (part.path("type").asString("")) {
                case "thinking" -> {
                    continue;
                }
                case "toolCall" -> {
                    if (part.path("id").isString())
                        part.put("id", callId(part.path("id").asString()));
                    part.remove("thoughtSignature");
                }
                case "text" -> unpairText(part);
                default -> {}
            }
            kept.add(part);
        }
        object.set("content", kept);
        return !kept.isEmpty();
    }

    /** A tool call id without the provider item id that Pi stores after a {@code |}. */
    private static String callId(String id) {
        int bar = id.indexOf('|');
        return bar < 0 ? id : id.substring(0, bar);
    }

    private static void unpairText(ObjectNode text) {
        JsonNode signature = text.remove("textSignature");
        if (signature == null || !signature.isString()) return;
        JsonNode parsed;
        try {
            parsed = JsonMapper.shared().readTree(signature.asString());
        } catch (JacksonException e) {
            return;
        }
        if (parsed.path("v").asInt(0) == 1 && parsed.path("phase").isString()) {
            ObjectNode kept = NODES.objectNode();
            kept.put("v", 1);
            kept.put("id", "");
            kept.put("phase", parsed.path("phase").asString());
            text.put("textSignature", kept.toString());
        }
    }

    /**
     * Pi leaves an answer the developer cut off out of every later request, because it ended {@code aborted} (or
     * {@code error} when the stop hit a tool). The path keeps what Hephaestus had written as an ordinary answer instead,
     * without the tool calls that never ran, so the stop marker reaches the model and no tool call lacks its result.
     */
    private static void keepCutOffAnswer(JsonNode message) {
        if (!(message instanceof ObjectNode object)
                || !"assistant".equals(object.path("role").asString(""))) {
            return;
        }
        String stopReason = object.path("stopReason").asString("");
        if (!"aborted".equals(stopReason) && !"error".equals(stopReason)) {
            return;
        }
        object.put("stopReason", "stop");
        object.remove("errorMessage");
        if (object.path("content") instanceof ArrayNode blocks) {
            ArrayNode kept = NODES.arrayNode();
            for (JsonNode block : blocks) {
                if (!"toolCall".equals(block.path("type").asString(""))) {
                    kept.add(block);
                }
            }
            object.set("content", kept);
        }
    }

    /** Appends a marker to a message's content, whether Pi stored it as a string or as content blocks. */
    private static void appendText(JsonNode message, String marker) {
        if (!(message instanceof ObjectNode object)) {
            return;
        }
        JsonNode content = object.path("content");
        if (content instanceof ArrayNode blocks) {
            blocks.addObject().put("type", "text").put("text", marker);
        } else {
            object.put("content", content.asString("") + "\n\n" + marker);
        }
    }
}
