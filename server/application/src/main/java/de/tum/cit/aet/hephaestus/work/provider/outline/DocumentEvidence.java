package de.tum.cit.aet.hephaestus.work.provider.outline;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.item.DocumentReferences;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import java.util.List;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.commonmark.node.Heading;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class DocumentEvidence implements EvidenceReader.Local {
    private static final Parser MARKDOWN =
            Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();
    private final DocumentServers servers;
    private final OutlineDocumentPermission permission;
    private final OutlineDocumentRepository documents;
    private final PublicRepositoryVisibility freshness;
    private final DocumentReferences references;

    @Override
    public boolean supports(ItemKind kind) {
        return DocumentEvents.DOCUMENT.equals(kind);
    }

    @Override
    public EvidencePieceDTO read(Request request) {
        var citation = request.citation();
        var id = request.item().sourceId();
        long ws = request.item().workspaceId();
        if (id == null
                || citation == null
                || !DocumentContentSource.SOURCE.equals(citation.source())
                || !permission.permits(ws, id)) return UNAVAILABLE;
        var server = documents
                .findAccess(ws, id)
                .flatMap(row -> servers.findActive(ws, row.connectionId()))
                .orElse(null);
        if (server == null || server.workspaceId() != ws || !server.active() || server.serverUrl() == null)
            return UNAVAILABLE;
        if (!(references
                                .references(ws, request.reader(), List.of(request.item()))
                                .get(request.item().itemId())
                        instanceof ProviderReference.Visible reference)
                || !reference.origin().sourceKey().equals(Long.toString(server.connectionId()))) return UNAVAILABLE;
        var doc =
                documents.findPassage(ws, id, server, freshness.maxAgeSeconds()).orElse(null);
        if (doc == null
                || doc.hash() == null
                || doc.collection().isBlank()
                || doc.collection().length() > 256
                || !doc.collection().equals(plain(doc.collection()))) return UNAVAILABLE;
        var version = DocumentEvents.version(doc.title(), doc.hash(), doc.archived(), doc.author());
        if (!version.value().equals(request.version()))
            return new EvidencePieceDTO.Quote(
                    "QUOTE", plain(citation.quote()), List.of("The document has changed since this review."));
        var body = doc.body();
        if (body == null || !"context/document.md".equals(citation.path()) || !citation.matches(body))
            return citation.quoteOnly();
        var lines = body.lines().toList();
        if (citation.endLine() > lines.size()) return citation.quoteOnly();
        String passage = plain(String.join(
                "\n",
                lines.subList(Math.max(0, citation.startLine() - 3), Math.min(lines.size(), citation.endLine() + 2))));
        String quote = plain(citation.quote());
        if (passage.length() > 4096 || !passage.contains(quote) || passage.indexOf(quote) != passage.lastIndexOf(quote))
            return citation.quoteOnly();
        var origin = reference.origin();
        var place = origin.collection(doc.collection(), doc.name() == null ? null : plain(doc.name()), false);
        var source = new ProviderReference.Visible(
                "AVAILABLE",
                reference.id(),
                reference.kind(),
                origin,
                reference.noun(),
                null,
                doc.title() == null ? null : plain(doc.title()),
                null,
                null,
                null,
                reference.state(),
                null,
                place.asPlace());
        return new EvidencePieceDTO.Passage(
                "PASSAGE",
                source,
                request.version(),
                request.observedAt(),
                List.of("Only the lines around this quote appear here."),
                headings(body, citation.startLine()),
                passage,
                quote);
    }

    static List<String> headings(String body, int line) {
        var path = new TreeMap<Integer, String>();
        var lines = body.lines().toList();
        for (var block = MARKDOWN.parse(body).getFirstChild(); block != null; block = block.getNext()) {
            if (!(block instanceof Heading heading) || heading.getSourceSpans().isEmpty()) continue;
            int at = heading.getSourceSpans().getFirst().getLineIndex();
            if (at >= line) break;
            path.tailMap(heading.getLevel()).clear();
            String title =
                    plain(lines.get(at).replaceFirst("^ {0,3}#{1,6}\\s+", "").strip());
            if (!title.isBlank() && title.length() <= 256) path.put(heading.getLevel(), title);
        }
        return List.copyOf(path.values());
    }
}
