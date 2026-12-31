package de.tum.cit.aet.hephaestus.work.integrations.outline.documentation;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import java.util.List;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Relevance-based document selection over the mirrored {@code outline.document} rows: Postgres full-text
 * search (websearch syntax, {@code simple} config) ranked by {@code ts_rank}. Consumed by
 * {@link OutlineDocumentProjector} to serve the agent SPI's {@code searchDocuments}; never exposed
 * outside this module.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineDocumentSelector {

    /** Hard ceiling on one search's breadth regardless of what a caller asks for. */
    static final int MAX_LIMIT = 50;

    private final OutlineDocumentRepository documentRepository;
    private final Outline sources;
    private final OutlineReaders readers;

    public OutlineDocumentSelector(
            OutlineDocumentRepository documentRepository, Outline sources, OutlineReaders readers) {
        this.documentRepository = documentRepository;
        this.sources = sources;
        this.readers = readers;
    }

    /** Live documents ranked by relevance to {@code queryText}; empty for a blank query or non-positive limit. */
    @Transactional(readOnly = true)
    public List<OutlineDocument> select(long workspaceId, long readerAccountId, @Nullable String queryText, int limit) {
        if (queryText == null || queryText.isBlank() || limit <= 0) {
            return List.of();
        }
        int wanted = Math.min(limit, MAX_LIMIT);
        var ranked = sources.active(workspaceId).stream()
                .flatMap(source -> readers.viewer(workspaceId, readerAccountId, source).stream()
                        .map(reader -> documentRepository.searchForReader(
                                workspaceId, source, reader, queryText.trim(), wanted)))
                .toList();
        // Each connection ranks its own documents. Take them in turn, so that a full page of one hides no other.
        return IntStream.range(0, wanted)
                .boxed()
                .flatMap(place ->
                        ranked.stream().filter(hits -> place < hits.size()).map(hits -> hits.get(place)))
                .limit(wanted)
                .toList();
    }
}
