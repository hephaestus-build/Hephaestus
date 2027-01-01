package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.Reference;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.commonmark.node.Heading;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OutlineReferences implements ItemReferenceSource.Local {
    private final Outline sources;
    private final OutlineDocumentRepository documents;
    private final OutlineReaders viewers;
    private final ItemOrigins.References words;
    private final OutlineActivityRepository activities;

    public boolean supports(ItemKind kind) {
        return DocumentEvents.DOCUMENT.equals(kind);
    }

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        var result = new HashMap<Long, ProviderReference>();
        preview(workspaceId, accountId, items).forEach((id, preview) -> result.put(id, preview.reference()));
        return Map.copyOf(result);
    }

    @Override
    public Map<Long, Preview> preview(long workspaceId, long accountId, Collection<ItemRef> items) {
        if (items.stream()
                .noneMatch(item -> item.workspaceId() == workspaceId
                        && supports(item.kind())
                        && IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                        && item.connectionId() != null)) return Map.of();
        var result = new HashMap<Long, Preview>();
        for (var source : sources.active(workspaceId)) {
            var requestedItems = items.stream()
                    .filter(item -> item.workspaceId() == workspaceId
                            && supports(item.kind())
                            && Objects.equals(item.connectionId(), source.connectionId()))
                    .map(ItemRef::itemId)
                    .toArray(Long[]::new);
            if (requestedItems.length == 0) continue;
            var ids = new HashMap<Long, Long>();
            for (var binding : documents.bindings(workspaceId, requestedItems)) {
                if (binding.connectionId() == source.connectionId()) ids.put(binding.id(), binding.itemId());
            }
            if (ids.isEmpty()) continue;
            var reader = viewers.viewer(workspaceId, accountId, source);
            if (reader.isEmpty()) continue;
            var origin = ProviderReference.Origin.connection(
                    source.connectionId(), IntegrationKind.OUTLINE, source.serverUrl());
            var name = words.name(IntegrationKind.OUTLINE.name(), DocumentEvents.DOCUMENT.value());
            var rows = documents.references(workspaceId, source, reader.get(), ids.keySet());
            var permitted = viewers.permitted(
                    source,
                    rows.stream()
                            .map(OutlineDocumentRepository.Reference::getId)
                            .toList());
            var parents = new HashMap<String, Reference>();
            for (var row : rows) if (permitted.contains(row.getId())) parents.put(row.getNativeId(), row);
            var requested = new HashSet<>(permitted);
            requested.retainAll(ids.keySet());
            if (requested.isEmpty()) continue;
            var events = activities.activity(workspaceId, source.connectionId(), requested);
            var allowed = viewers.permittedSubjects(
                    source,
                    events.stream()
                            .flatMap(event -> event.subjects().stream())
                            .distinct()
                            .toList());
            var byDocument = events.stream()
                    .filter(event -> !event.at().isAfter(reader.get().now()) && allowed.containsAll(event.subjects()))
                    .collect(Collectors.groupingBy(OutlineActivityRepository.Activity::id));
            for (var row : rows) {
                Long id = ids.get(row.getId());
                if (id == null || !permitted.contains(row.getId())) continue;
                String address = OutlineLinks.document(source.serverUrl(), row.getSlug());
                var state = row.getArchived() == null
                        ? new ProviderReference.State("ACTIVE", "Active", row.getUpdated())
                        : new ProviderReference.State("ARCHIVED", "Archived", row.getArchived());
                var place = row.getVisibleCollection() == null
                        ? null
                        : new ProviderReference.VisiblePlace(
                                "AVAILABLE",
                                Long.toString(row.getVisibleCollection()),
                                "collection",
                                origin,
                                new ProviderReference.Noun("collection", "collections"),
                                null,
                                row.getCollection(),
                                null,
                                null,
                                null,
                                null,
                                null);
                var reference = new ProviderReference.Visible(
                        "AVAILABLE",
                        id.toString(),
                        DocumentEvents.DOCUMENT.value(),
                        origin,
                        new ProviderReference.Noun(name.one(), name.many()),
                        null,
                        row.getTitle(),
                        breadcrumb(row, parents),
                        address,
                        null,
                        state,
                        null,
                        place);
                var at = row.getPublished();
                String activity = "PUBLISHED";
                if (row.getUpdated() != null && row.getUpdated().isAfter(at)) {
                    at = row.getUpdated();
                    activity = "UPDATED";
                }
                if (row.getArchived() != null && !row.getArchived().isBefore(at)) {
                    at = row.getArchived();
                    activity = "ARCHIVED";
                }
                for (var event : byDocument.getOrDefault(row.getId(), List.of())) {
                    if (row.getRevision() == event.revision()
                            && row.getRegistration() == event.registration()
                            && row.getGeneration() == event.generation()
                            && event.at().isAfter(at)) {
                        at = event.at();
                        activity = event.kind();
                    }
                }
                result.put(id, new Preview(reference, at, Long.toString(row.getRevision()), activity));
            }
        }
        return Map.copyOf(result);
    }

    static @Nullable String breadcrumb(Reference row, Map<String, Reference> admitted) {
        var seen = new HashSet<String>();
        var names = new ArrayDeque<String>();
        seen.add(row.getNativeId());
        var next = row.getParent();
        while (next != null) {
            var parent = admitted.get(next);
            if (parent == null
                    || !seen.add(next)
                    || names.size() == 8
                    || row.getRegistration() != parent.getRegistration()
                    || row.getGeneration() != parent.getGeneration()) return null;
            var title = parent.getTitle();
            if (title == null || title.isBlank()) return null;
            names.addFirst(title);
            next = parent.getParent();
        }
        return names.isEmpty() ? null : String.join(" / ", names);
    }

    private static final Parser MARKDOWN =
            Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();

    /** Use source lines in the verified version. Never turn a title into an unverified Outline fragment. */
    static List<String> headings(String body, int line) {
        var levels = new TreeMap<Integer, String>();
        for (var block = MARKDOWN.parse(body).getFirstChild(); block != null; block = block.getNext()) {
            if (!(block instanceof Heading heading) || heading.getSourceSpans().isEmpty()) continue;
            if (heading.getSourceSpans().getFirst().getLineIndex() >= line) break;
            levels.tailMap(heading.getLevel()).clear();
            if (heading.getFirstChild() instanceof Text text
                    && text.getNext() == null
                    && !text.getLiteral().isBlank())
                levels.put(heading.getLevel(), EvidenceReader.plain(text.getLiteral()));
        }
        return List.copyOf(levels.values());
    }

    public EvidencePiece readPassage(EvidenceReader.Request request) {
        var item = request.item();
        var citation = request.citation();
        Long mirrorId = documents.mirrorId(item);
        Long connection = item.connectionId();
        if (mirrorId == null
                || connection == null
                || citation == null
                || request.discussion()
                || !DocumentContentSource.SOURCE.equals(citation.source())
                || citation.side() != null
                || citation.commit() != null
                || citation.quote().isBlank()
                || !List.of("context/document.md", "item/document.md").contains(citation.path()))
            return EvidencePiece.UNAVAILABLE;
        var reference =
                references(item.workspaceId(), request.reader(), List.of(item)).get(item.itemId());
        if (reference == null) return EvidencePiece.UNAVAILABLE;
        var document = sources.recorded(item.workspaceId(), connection)
                .flatMap(source -> viewers.viewer(item.workspaceId(), request.reader(), source)
                        .flatMap(reader -> documents.forReader(item.workspaceId(), source, reader, mirrorId)));
        if (document.isEmpty()) return EvidencePiece.UNAVAILABLE;
        var row = document.get();
        var body = row.getBodyMarkdown();
        var hash = row.getContentHash();
        if (body == null
                || hash == null
                || !OutlineDocumentSnapshot.of(row).itemVersion(hash).value().equals(request.version())
                || !citation.matches(body)) return EvidencePiece.UNAVAILABLE;
        var lines = body.lines()
                .skip(citation.startLine() - 1L)
                .limit(citation.endLine() - citation.startLine() + 1L)
                .toList();
        return new EvidencePiece.Passage(
                "PASSAGE",
                reference,
                request.version(),
                request.observedAt(),
                List.of(),
                headings(body, citation.startLine()),
                EvidenceReader.plain(String.join("\n", lines)),
                EvidenceReader.plain(citation.quote()));
    }
}
