package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationUsedSourceDTO.ContextDocument;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationUsedSourceDTO.Kind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.AnswerSources;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Derives What Hephaestus used for one answer from the tool calls that its turn stored, and from the outcomes of those
 * calls (ADR 0157 decision 8). It reads only the calls' arguments and whether each result was an error, never the
 * content of a result. It counts sources and names only the context documents, whose names are the product's own. It
 * never claims to list everything, because the turn also read the conversation, which the app says in a fixed line.
 */
final class ConversationAnswerUses {

    /** The tools whose calls open a source. The link tools are what the answer cited, so they stay out. */
    static final Set<String> OPENING_TOOLS = Set.of("read", "bash", "load_context", "search_conversation");

    /** Where the turn's working directory is, as the host names paths in it. */
    private static final String ROOT = "/workspace/work/";

    /** The sandbox's home directory, which a leading {@code ~} names ({@code PiRunnerProfile.AGENT_HOME}). */
    private static final String HOME = "/tmp/home";

    private static final String DOCUMENTS = "inputs/context/";

    private ConversationAnswerUses() {}

    /** One stored tool call: its id, its tool and its {@code path} argument, if it has one. */
    record ToolUse(String callId, String tool, @Nullable String path) {}

    /** What one call's result was: an error or not, and whether a deletion erased what it held. */
    record Outcome(String callId, String tool, boolean error, boolean erased) {}

    /**
     * What the answer used. A call whose result the turn did not store is listed under could not check, because nothing
     * shows that it opened its source. A call whose result was erased is not listed, because its source is gone.
     *
     * @param recorded whether the turn stored its entries with their tool calls
     * @param uses the turn's calls of {@link #OPENING_TOOLS}, in call order
     * @param outcomes the outcomes of those calls, paired with a call by its id and tool
     * @param cited whether a message of the answer links an observation, a problem or feedback
     * @param askedFromPage whether the person asked from a page of the app
     * @param sources the sources that the answer's attempt recorded, in the order of their first use ({@link
     *     AnswerSources})
     */
    static ConversationAnswerUseDTO of(
            boolean recorded,
            List<ToolUse> uses,
            List<Outcome> outcomes,
            boolean cited,
            boolean askedFromPage,
            List<AnswerSources.Source> sources) {
        List<ConversationAnswerRefDTO> refs = refs(sources);
        if (!recorded) return ConversationAnswerUseDTO.unrecorded(cited, askedFromPage, refs);
        Map<String, Outcome> byCall = new HashMap<>();
        for (Outcome outcome : outcomes) byCall.put(outcome.callId() + ":" + outcome.tool(), outcome);
        Sources read = new Sources();
        Sources couldNot = new Sources();
        for (ToolUse use : uses) {
            Outcome outcome = byCall.get(use.callId() + ":" + use.tool());
            if (outcome != null && outcome.erased()) continue;
            Sources into = outcome == null || outcome.error() ? couldNot : read;
            switch (use.tool()) {
                case "load_context" -> into.add(Kind.REPOSITORY, null, repository(use.path()));
                case "read" -> {
                    String path = path(use.path());
                    if (path.startsWith(DOCUMENTS)) {
                        into.add(
                                Kind.CONTEXT_DOCUMENT,
                                ContextDocument.ofFile(path.substring(DOCUMENTS.length()))
                                        .orElse(null),
                                path);
                    } else {
                        into.add(Kind.FILES, null, path);
                    }
                }
                case "bash" -> into.add(Kind.COMMAND, null, use.callId());
                case "search_conversation" -> into.add(Kind.CONVERSATION_SEARCH, null, use.callId());
                default -> {}
            }
        }
        return new ConversationAnswerUseDTO(true, read.list(), couldNot.list(), cited, askedFromPage, refs, List.of());
    }

    /** The sources as the app shows them, in the order of their first use. */
    private static List<ConversationAnswerRefDTO> refs(List<AnswerSources.Source> sources) {
        return sources.stream()
                .map(source -> new ConversationAnswerRefDTO(source.kind(), source.available()))
                .toList();
    }

    /** The repository that a {@code load_context} call named, without its {@code @ref}, only to count it once. */
    private static String repository(@Nullable String argument) {
        String path = argument == null ? "" : argument.strip();
        int at = path.indexOf('@');
        return path(at < 0 ? path : path.substring(0, at));
    }

    /**
     * A call's path, resolved as the sandbox resolves it ({@code outsideWorkspace} in {@code pi-agent-sandbox.ts}) and
     * relative to the working directory when it lies there, only to count each file once: {@code INDEX.md},
     * {@code @INDEX.md} and {@code inputs/../INDEX.md} are one file.
     */
    private static String path(@Nullable String argument) {
        String path = argument == null ? "" : argument.strip();
        if (path.startsWith("@")) path = path.substring(1);
        if (path.equals("~") || path.startsWith("~/")) path = HOME + path.substring(1);
        if (!path.startsWith("/")) path = ROOT + path;
        Deque<String> parts = new ArrayDeque<>();
        // The limit keeps empty parts, which the loop skips, so a trailing slash cannot change the result.
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                parts.pollLast();
            } else {
                parts.addLast(part);
            }
        }
        String resolved = "/" + String.join("/", parts);
        return resolved.startsWith(ROOT) ? resolved.substring(ROOT.length()) : resolved;
    }

    /**
     * Sources in the order of their first use. A document counts once; repositories, files, commands and searches count
     * once for each distinct key, so two reads of one file are one file.
     */
    private static final class Sources {
        private final Map<String, Set<String>> keys = new LinkedHashMap<>();
        private final Map<String, ConversationUsedSourceDTO> byGroup = new LinkedHashMap<>();

        void add(Kind kind, @Nullable ContextDocument document, String key) {
            String group = kind == Kind.CONTEXT_DOCUMENT ? kind + ":" + document : kind.name();
            Set<String> seen = keys.computeIfAbsent(group, ignored -> new LinkedHashSet<>());
            seen.add(kind == Kind.CONTEXT_DOCUMENT && document != null ? "" : key);
            byGroup.put(group, new ConversationUsedSourceDTO(kind, document, seen.size()));
        }

        List<ConversationUsedSourceDTO> list() {
            return new ArrayList<>(byGroup.values());
        }
    }
}
