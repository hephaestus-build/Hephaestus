package de.tum.cit.aet.hephaestus.mentor.agent.context;

import de.tum.cit.aet.hephaestus.mentor.agent.context.providers.conversation.PracticeCatalogContentSource;
import de.tum.cit.aet.hephaestus.mentor.agent.context.providers.conversation.WorkspaceContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
public class WorkspaceContextBuilder {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceContextBuilder.class);

    // ADR 0161. Neither workspace source serves detail paths.
    static final Set<Class<? extends ContentSource>> WORKSPACE_SOURCES =
            Set.of(PracticeCatalogContentSource.class, WorkspaceContentSource.class);

    /**
     * The sources that a Slack grant adds: only those that hold one of the categories the grant's terms name (ADR 0161
     * decision 4). No current source holds one without other personal data, so it is empty.
     * {@code WorkspaceContextBuilderTest} pins it: a source added here also needs a test that names its category.
     */
    static final Set<Class<? extends ContentSource>> GRANTED_ADDITIONS = Set.of();

    private final List<ContentSource> conversationSources;

    public WorkspaceContextBuilder(List<ContentSource> conversationSources) {
        var sorted = new ArrayList<>(conversationSources);
        AnnotationAwareOrderComparator.sort(sorted);
        this.conversationSources = List.copyOf(sorted);
    }

    private static boolean allowed(ContentSource source, Access access, boolean detail) {
        if (access == Access.FULL) return true;
        Class<?> type = AopUtils.getTargetClass(source);
        return (!detail && WORKSPACE_SOURCES.contains(type))
                || (access == Access.GRANTED && GRANTED_ADDITIONS.contains(type));
    }

    public Optional<JsonNode> read(
            long workspaceId, long accountId, String path, Access access, ConversationContextRequest.Sources sources) {
        var values = conversationSources.stream()
                .filter(source -> allowed(source, access, true))
                .map(source -> source.read(workspaceId, accountId, path, sources))
                .flatMap(Optional::stream)
                .toList();
        if (values.size() > 1) throw new IllegalStateException("A conversation resource has multiple owners");
        return values.stream().findFirst().map(WorkspaceContextBuilder::marked);
    }

    /** The resource with each hidden character in its text marked ({@link HiddenCharacters}). */
    private static JsonNode marked(JsonNode node) {
        if (node.isString()) return markedString(node);
        if (!node.isContainer()) return node;
        JsonNode copy = node.deepCopy();
        markInPlace(copy);
        return copy;
    }

    private static JsonNode markedString(JsonNode node) {
        String text = node.asString();
        return HiddenCharacters.hides(text) ? JsonNodeFactory.instance.stringNode(HiddenCharacters.mark(text)) : node;
    }

    private static void markInPlace(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> property : List.copyOf(object.properties())) {
                if (property.getValue().isString()) object.set(property.getKey(), markedString(property.getValue()));
                else markInPlace(property.getValue());
            }
        } else if (node instanceof ArrayNode array) {
            for (int index = 0; index < array.size(); index++) {
                if (array.get(index).isString()) array.set(index, markedString(array.get(index)));
                else markInPlace(array.get(index));
            }
        }
    }

    public Map<String, byte[]> build(ConversationContextRequest request) {
        var files = new LinkedHashMap<String, byte[]>();
        for (var source : conversationSources) {
            if (!allowed(source, request.access(), false)) continue;
            if (!source.supports(request)) continue;
            var contributed = new LinkedHashMap<String, byte[]>();
            try {
                source.contribute(request, contributed);
            } catch (RuntimeException failure) {
                if (source.required()) throw failure;
                log.warn(
                        "Conversation context source unavailable: source={}, failure={}",
                        source.getClass().getSimpleName(),
                        failure.getClass().getSimpleName());
                continue;
            }
            contributed.forEach((path, bytes) -> {
                if (!source.ownsPath(path)
                        || files.putIfAbsent(
                                        path, HiddenCharacters.markUtf8(bytes).clone())
                                != null) {
                    throw new IllegalStateException("A conversation source wrote an undeclared or duplicate path");
                }
            });
        }
        return files;
    }
}
