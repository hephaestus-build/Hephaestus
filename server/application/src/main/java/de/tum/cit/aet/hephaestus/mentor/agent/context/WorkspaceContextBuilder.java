package de.tum.cit.aet.hephaestus.mentor.agent.context;

import de.tum.cit.aet.hephaestus.agentruns.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.mentor.agent.context.providers.conversation.PracticeCatalogContentSource;
import de.tum.cit.aet.hephaestus.mentor.agent.context.providers.conversation.WorkspaceContentSource;
import de.tum.cit.aet.hephaestus.work.agent.context.CaptureConsentRefusedException;
import de.tum.cit.aet.hephaestus.work.agent.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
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
    private final List<ItemSource> itemSources;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final JobFolderIndexBuilder manifests;

    public WorkspaceContextBuilder(
            List<ContentSource> conversationSources,
            List<ItemSource> itemSources,
            ClasspathSourceCatalogRegistry catalogs,
            JobFolderIndexBuilder manifests) {
        var sorted = new ArrayList<>(conversationSources);
        AnnotationAwareOrderComparator.sort(sorted);
        this.conversationSources = List.copyOf(sorted);
        this.itemSources = List.copyOf(itemSources);
        this.catalogs = catalogs;
        this.manifests = manifests;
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

    /**
     * Captures one source. A consent refusal names that source, so the caller can withhold only the practices that read
     * it. The item's source owns every other failure.
     */
    private static CaptureContribution captured(
            ItemSource owner, ItemSnapshot item, CaptureRequest request, SourceKind kind, Set<SourceKind> permitted) {
        try {
            return owner.capture(
                    item,
                    new CaptureRequest(
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            Set.of(kind),
                            request.sourceContractVersion(),
                            request.scriptContractVersion(),
                            request.scanPaths(),
                            permitted,
                            request.eventId()));
        } catch (RuntimeException failure) {
            var refusal = ItemCaptureException.consentRefusalIn(failure);
            if (refusal == null) {
                throw failure;
            }
            throw new CaptureConsentRefusedException(kind, refusal);
        }
    }

    @SuppressWarnings("ReferenceEquality") // Throwable rejects suppression of the same exception instance.
    public PreparedEvidence prepare(ItemSnapshot item, CaptureRequest request) {
        var matching = itemSources.stream()
                .filter(source -> source.supports(item.item()))
                .toList();
        if (matching.size() != 1)
            throw new IllegalStateException("The item must have exactly one installed capture source");
        var contributions = new LinkedHashMap<SourceKind, CaptureContribution>();
        try {
            var kinds = request.sources().stream()
                    .sorted(Comparator.comparing(SourceKind::value))
                    .toList();
            for (var kind : kinds) {
                if (!catalogs.current().version().value().equals(request.sourceContractVersion())
                        || !catalogs.requireSource(kind)
                                .appliesTo(item.item().kind().value()))
                    throw new IllegalArgumentException("The requested source contract does not match the item");
            }
            var permitted = kinds.stream()
                    .filter(kind -> catalogs.isSourceUsePermitted(kind, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .collect(Collectors.toUnmodifiableSet());
            for (var kind : kinds) {
                var contribution = permitted.contains(kind)
                        ? captured(matching.getFirst(), item, request, kind, permitted)
                        : CaptureContribution.unavailable(Set.of(kind), SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE);
                contributions.put(kind, contribution);
            }
            return manifests.build(item.item().kind(), contributions);
        } catch (RuntimeException failure) {
            try {
                CaptureContribution.closeAll(List.copyOf(contributions.values()));
            } catch (Exception cleanupFailure) {
                if (failure != cleanupFailure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }
}
