package de.tum.cit.aet.hephaestus.conversation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Reads Pi session entries (Pi {@code docs/session-format.md}) into ledger kinds, plain text and links. */
final class ConversationPiEntries {

    /** Hephaestus's link tools (main's conversation protocol): what they show, by the id argument each one names. */
    enum LinkKind {
        RESULT("link_result", "resultId"),
        PROBLEM("link_problem", "problemId"),
        FEEDBACK("show_feedback", "feedbackId");

        final String tool;
        final String idArgument;

        LinkKind(String tool, String idArgument) {
            this.tool = tool;
            this.idArgument = idArgument;
        }

        static @Nullable LinkKind of(String tool) {
            for (LinkKind kind : values()) {
                if (kind.tool.equals(tool)) {
                    return kind;
                }
            }
            return null;
        }
    }

    /**
     * The tools whose results copy other people's data ({@link ConversationEntryRepository#COPIES_PERSON_DATA}): the context
     * folder's {@code read}, {@code bash} and {@code load_context}, and {@code fetch_context}, which earlier turns
     * stored.
     */
    static final List<String> COPYING_TOOLS = List.of("read", "bash", "load_context", "fetch_context");

    /**
     * A well-formed id in any letter case. {@link UUID#fromString} alone takes shorter groups too. The database
     * function {@code conversation_receipt_words} matches the same form, so a receipt and the timeline read the same
     * calls.
     */
    static final Pattern CANONICAL_ID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * The tool with which the model signals a fixed reply (ADR 0157 decisions 12 and 13). It is local to the runner
     * ({@code turn.ts}): its successful result is the whole signal.
     */
    static final String REFER_TO_PEOPLE = "refer_to_people";

    private ConversationPiEntries() {}

    /** A {@code refer_to_people} call with a known reason: its tool call id and the fixed reply that it asks for. */
    record Referral(String callId, ConversationFixedReplyDTO.Kind kind) {}

    /**
     * A link tool call: the tool call id, what it shows (a result, a problem or prepared feedback), its id, and Hephaestus's
     * words about it, which are shown to the developer.
     */
    record Link(String callId, LinkKind kind, UUID id, String text) {

        /** This call as {@code turnId} made it. */
        ShownCall in(UUID turnId) {
            return new ShownCall(turnId, callId, kind.tool);
        }
    }

    /**
     * A link tool call that succeeded: the turn that made it, its tool call id and its tool. A call id is unique only
     * in its turn, so a call shows only with a result of its own turn and tool.
     */
    record ShownCall(UUID turnId, String callId, String tool) {}

    static ConversationEntry.Kind kind(JsonNode piEntry) {
        String type = piEntry.path("type").asString("");
        if (type.equals("compaction")) {
            return ConversationEntry.Kind.SUMMARY;
        }
        if (!type.equals("message")) {
            return ConversationEntry.Kind.SYSTEM;
        }
        return switch (piEntry.path("message").path("role").asString("")) {
            case "user" -> ConversationEntry.Kind.USER;
            case "assistant" -> ConversationEntry.Kind.ANSWER;
            case "toolResult" -> ConversationEntry.Kind.TOOL_RESULT;
            default -> ConversationEntry.Kind.SYSTEM;
        };
    }

    /** Whether the entry is a result of a {@link #COPYING_TOOLS} tool, which can copy anyone's data in its workspace. */
    static boolean copiesPersonData(@Nullable JsonNode piEntry) {
        return piEntry != null
                && kind(piEntry) == ConversationEntry.Kind.TOOL_RESULT
                && COPYING_TOOLS.contains(
                        piEntry.path("message").path("toolName").asString(""));
    }

    /**
     * The text search and the app read: a message's text blocks (never thinking or tool calls), or a summary. A tool
     * result has none; its payload holds it.
     */
    static String text(JsonNode piEntry) {
        if (piEntry.path("type").asString("").equals("compaction")) {
            return piEntry.path("summary").asString("");
        }
        JsonNode message = piEntry.path("message");
        if ("toolResult".equals(message.path("role").asString(""))) {
            return "";
        }
        return messageText(message.path("content"));
    }

    /**
     * The text Hephaestus wrote so far in a host's partial answer ({@code messages}: the turn's assistant messages, the last
     * one maybe unfinished), as the app shows the stored messages: each message's text a paragraph of its own. With
     * {@code toFirstFeedback}, the text ends with the first message that calls a link tool: what it shows follows that
     * message, and only the stored answer carries it.
     */
    static String partialText(JsonNode partial, boolean toFirstFeedback) {
        List<String> paragraphs = new ArrayList<>();
        for (JsonNode message : partial.path("messages")) {
            String text = messageText(message.path("content"));
            if (!text.isBlank()) {
                paragraphs.add(text);
            }
            if (toFirstFeedback && !messageLinks(message).isEmpty()) {
                break;
            }
        }
        return String.join("\n\n", paragraphs);
    }

    /**
     * The link tool calls in {@code appended}, one turn's entries, whose tool result is no error: the calls whose words the app
     * shows ({@link ConversationEntryRepository#SUCCEEDED_LINK_RESULT} reads the same results). A turn's end appends a call
     * and its result together.
     */
    static Set<ShownCall> succeededLinkCalls(UUID turnId, List<JsonNode> appended) {
        Set<ShownCall> succeeded = new HashSet<>();
        for (JsonNode piEntry : appended) {
            JsonNode message = piEntry.path("message");
            String tool = message.path("toolName").asString("");
            if ("toolResult".equals(message.path("role").asString(""))
                    && LinkKind.of(tool) != null
                    && !message.path("isError").asBoolean(false)) {
                succeeded.add(new ShownCall(turnId, message.path("toolCallId").asString(""), tool));
            }
        }
        return succeeded;
    }

    /**
     * The fixed reply of one turn's entries: the reason of the turn's last {@code refer_to_people} call whose result is no
     * error, or {@code null}. A failed call shows nothing, so the turn shows its words as usual. This is the one rule.
     * The end of the turn stores the turn as it decides ({@link #withFixedReply}). The views read it back from the
     * stored calls, by the call ids whose result succeeded ({@link ConversationEntryRepository#findSucceededReferrals}).
     */
    static ConversationFixedReplyDTO.@Nullable Kind fixedReply(List<JsonNode> turnEntries) {
        return fixedReply(turnEntries, succeededReferrals(turnEntries));
    }

    /**
     * The fixed reply of assistant message entries of one turn, in order, given the ids of the turn's
     * {@code refer_to_people} calls whose result is no error: the reason of the last of those calls, or {@code null}.
     */
    static ConversationFixedReplyDTO.@Nullable Kind fixedReply(Collection<JsonNode> answers, Set<String> succeeded) {
        ConversationFixedReplyDTO.Kind kind = null;
        for (JsonNode piEntry : answers) {
            for (Referral referral : referrals(piEntry)) {
                if (succeeded.contains(referral.callId())) {
                    kind = referral.kind();
                }
            }
        }
        return kind;
    }

    /** The tool call ids of the {@code refer_to_people} results among one turn's entries that are no error. */
    private static Set<String> succeededReferrals(List<JsonNode> turnEntries) {
        Set<String> succeeded = new HashSet<>();
        for (JsonNode piEntry : turnEntries) {
            JsonNode message = piEntry.path("message");
            if ("toolResult".equals(message.path("role").asString(""))
                    && REFER_TO_PEOPLE.equals(message.path("toolName").asString(""))
                    && !message.path("isError").asBoolean(false)) {
                succeeded.add(message.path("toolCallId").asString(""));
            }
        }
        return succeeded;
    }

    /**
     * The {@code refer_to_people} calls of a Pi assistant message entry, in order. A call without a known reason asks
     * for no fixed reply.
     */
    static List<Referral> referrals(@Nullable JsonNode piEntry) {
        if (piEntry == null) {
            return List.of();
        }
        List<Referral> referrals = new ArrayList<>();
        for (JsonNode block : piEntry.path("message").path("content")) {
            if (!"toolCall".equals(block.path("type").asString(""))
                    || !REFER_TO_PEOPLE.equals(block.path("name").asString(""))) {
                continue;
            }
            String reason = block.path("arguments").path("reason").asString("");
            for (ConversationFixedReplyDTO.Kind kind : ConversationFixedReplyDTO.Kind.values()) {
                if (kind.name().equals(reason)) {
                    referrals.add(new Referral(block.path("id").asString(""), kind));
                }
            }
        }
        return referrals;
    }

    /**
     * One turn's entries as the turn stores them. A turn that shows a fixed reply ({@link #fixedReply}) stores no model
     * words and shows no feedback: each assistant message keeps only its tool calls, without its text and its thinking,
     * and the link tool calls and their results are left out. The {@code refer_to_people} call and its result stay, so
     * the next turn's model reads that the fixed reply was shown. Every reader reads this projection: the app, Slack,
     * search, the next turn's path, its summaries and the export. Any other turn's entries are returned unchanged.
     */
    static List<JsonNode> withFixedReply(List<JsonNode> turnEntries) {
        if (fixedReply(turnEntries) == null) {
            return turnEntries;
        }
        List<JsonNode> stored = new ArrayList<>(turnEntries.size());
        for (JsonNode piEntry : turnEntries) {
            JsonNode message = piEntry.path("message");
            String role = message.path("role").asString("");
            if ("toolResult".equals(role)
                    && LinkKind.of(message.path("toolName").asString("")) != null) {
                continue;
            }
            if (kind(piEntry) != ConversationEntry.Kind.ANSWER) {
                stored.add(piEntry);
                continue;
            }
            ArrayNode calls = JsonNodeFactory.instance.arrayNode();
            for (JsonNode block : message.path("content")) {
                if ("toolCall".equals(block.path("type").asString(""))
                        && LinkKind.of(block.path("name").asString("")) == null) {
                    calls.add(block);
                }
            }
            ObjectNode withoutWords = (ObjectNode) piEntry.deepCopy();
            ((ObjectNode) withoutWords.path("message")).set("content", calls);
            stored.add(withoutWords);
        }
        return stored;
    }

    /**
     * The words the app shows for a Hephaestus message: its text, then the {@code text} of each link call in
     * {@code succeeded}, in call order. Thinking, other tool calls and tool results stay out.
     */
    static String searchText(JsonNode piEntry, UUID turnId, Set<ShownCall> succeeded) {
        List<String> words = new ArrayList<>();
        String text = text(piEntry);
        if (!text.isEmpty()) {
            words.add(text);
        }
        links(piEntry).stream()
                .filter(link -> succeeded.contains(link.in(turnId)))
                .forEach(link -> words.add(link.text()));
        return String.join("\n\n", words);
    }

    /**
     * The link tool calls of a Pi assistant message entry, in order. A call without a valid id or without a
     * {@code text} argument shows nothing, so it is not a link.
     */
    static List<Link> links(@Nullable JsonNode piEntry) {
        return piEntry == null ? List.of() : messageLinks(piEntry.path("message"));
    }

    /**
     * The feedback the host may have shown in an attempt: the {@code show_feedback} calls of the entries it appended
     * and of its last partial answer, whatever their results. A stop or a failure can cut a call off after its words
     * were on screen.
     */
    static Set<UUID> feedbackCalled(List<JsonNode> appended, @Nullable JsonNode partial) {
        Set<UUID> called = new HashSet<>();
        for (JsonNode piEntry : appended) {
            links(piEntry).stream()
                    .filter(link -> link.kind() == LinkKind.FEEDBACK)
                    .forEach(link -> called.add(link.id()));
        }
        if (partial != null) {
            for (JsonNode message : partial.path("messages")) {
                messageLinks(message).stream()
                        .filter(link -> link.kind() == LinkKind.FEEDBACK)
                        .forEach(link -> called.add(link.id()));
            }
        }
        return called;
    }

    /**
     * The feedback a partial answer called, as a partial answer without words: each {@code show_feedback} call with its id
     * and an empty text. A settlement reads it after the words are dropped ({@link #feedbackCalled}), so it still knows
     * what the person may have seen.
     */
    static String feedbackCallsOnly(JsonNode partial) {
        ArrayNode content = JsonNodeFactory.instance.arrayNode();
        for (JsonNode message : partial.path("messages")) {
            for (Link link : messageLinks(message)) {
                if (link.kind() != LinkKind.FEEDBACK) continue;
                ObjectNode call = content.addObject()
                        .put("type", "toolCall")
                        .put("id", link.callId())
                        .put("name", LinkKind.FEEDBACK.tool);
                call.putObject("arguments")
                        .put(LinkKind.FEEDBACK.idArgument, link.id().toString())
                        .put("text", "");
            }
        }
        ObjectNode calls = JsonNodeFactory.instance.objectNode();
        calls.putArray("messages").addObject().set("content", content);
        return calls.toString();
    }

    private static List<Link> messageLinks(JsonNode message) {
        List<Link> links = new ArrayList<>();
        for (JsonNode block : message.path("content")) {
            JsonNode arguments = block.path("arguments");
            LinkKind kind = "toolCall".equals(block.path("type").asString(""))
                    ? LinkKind.of(block.path("name").asString(""))
                    : null;
            if (kind == null || !arguments.path("text").isString()) {
                continue;
            }
            String id = arguments.path(kind.idArgument).asString("");
            // The tool refuses a call without a valid id, so the call showed nothing.
            if (CANONICAL_ID.matcher(id).matches()) {
                links.add(new Link(
                        block.path("id").asString(""),
                        kind,
                        UUID.fromString(id),
                        arguments.path("text").asString()));
            }
        }
        return links;
    }

    private static String messageText(JsonNode content) {
        if (content.isString()) {
            return content.asString();
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode block : content) {
            if (block.path("type").asString("").equals("text")) {
                texts.add(block.path("text").asString(""));
            }
        }
        return String.join("\n\n", texts);
    }
}
