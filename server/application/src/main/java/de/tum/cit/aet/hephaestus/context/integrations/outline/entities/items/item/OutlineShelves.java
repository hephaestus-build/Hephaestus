package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Listed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.OpenComment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineAccess.Access;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** The collections and documents that one reader may list, over all connections of the workspace. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
class OutlineShelves {
    private final OutlineAccess access;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;
    private final OutlineCollectionRepository collections;

    /**
     * @param updatedAt when everything in it was last read; null if that did not happen yet
     * @param complete whether everything in it was read once
     */
    record Collected(
            Visible reference, boolean archived, @Nullable Instant updatedAt, boolean complete) {}

    private static final Comparator<Collected> BY_NAME = Comparator.comparing((Collected collection) ->
                    Objects.requireNonNullElse(collection.reference().title(), ""))
            .thenComparing(collection -> collection.reference().id());

    /** The collections with a document that the reader may list, by name. */
    public List<Collected> collections(Access reading) {
        return collections(reading, listed(reading, access.occurrences(reading)));
    }

    // A document can be withheld for its writers. A collection with no other document is then not named either.
    private List<Collected> collections(Access access, List<Listed> shown) {
        var server = access.server();
        var readable = shown.stream().map(Listed::registration).collect(Collectors.toSet());
        readable.retainAll(documents.visibleCollections(server.workspaceId(), server, access.reader(), 0));
        return collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId()).stream()
                .filter(collection -> readable.contains(collection.getId()))
                .map(collection -> new Collected(
                        access.origin().collection(Long.toString(collection.getId()), collection.getName(), false),
                        collection.getArchivedAt() != null,
                        collection.getDocumentsSyncedAt(),
                        collection.getSyncStatus() == OutlineCollection.SyncStatus.COMPLETE))
                .sorted(BY_NAME)
                .toList();
    }

    /**
     * One document that the reader may list.
     *
     * @param updated the last edit, also one whose author is not named; it decides alone whether a document is quiet
     * @param rows newest first; the first publication is always among them
     */
    record Shelved(
            ItemRef item,
            OutlineAccess.Authors authors,
            @Nullable String collection,
            @Nullable String parent,
            @Nullable String title,
            Instant updated,
            List<Occurrence> rows,
            List<OpenComment> open) {}

    /** @param collections by id, in the order of their names */
    record Shelf(Map<String, Collected> collections, List<Shelved> documents) {}

    /**
     * An answer from every document that the reader may list. A direct share need not reveal the collection. What {@code answer}
     * reads is of the same moment as the documents, so a move or a withheld writer cannot mix two states in it.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public <T> Optional<T> read(long workspaceId, long accountId, Function<Shelf, T> answer) {
        var shelves = access.of(workspaceId, accountId, null).stream()
                .map(this::shelf)
                .toList();
        var collections = shelves.stream()
                .flatMap(shelf -> shelf.collections().values().stream())
                .sorted(BY_NAME)
                .collect(byId());
        if (shelves.stream().allMatch(shelf -> shelf.documents().isEmpty())) return Optional.empty();
        return Optional.of(answer.apply(new Shelf(
                collections,
                shelves.stream().flatMap(shelf -> shelf.documents().stream()).toList())));
    }

    private static Collector<Collected, ?, Map<String, Collected>> byId() {
        return Collectors.toMap(
                collection -> collection.reference().id(),
                Function.identity(),
                (first, second) -> first,
                LinkedHashMap::new);
    }

    private List<Listed> listed(Access access, Map<Long, List<Occurrence>> occurrences) {
        var server = access.server();
        return documents.listed(server.workspaceId(), server, access.reader(), 0).stream()
                .filter(row -> occurrences.containsKey(row.itemId()))
                .toList();
    }

    private Shelf shelf(Access reading) {
        var server = reading.server();
        var reader = reading.reader();
        var occurrences = access.occurrences(reading);
        var listed = listed(reading, occurrences);
        var ids = listed.stream().collect(Collectors.toMap(Listed::nativeId, Listed::itemId));
        var comments = documents.openComments(server.workspaceId(), server, reader, 0);
        var permitted = viewers.permittedSubjects(
                server, comments.stream().map(OpenComment::author).distinct().toList());
        var open = comments.stream()
                .filter(comment -> permitted.contains(comment.author()))
                .collect(Collectors.groupingBy(OpenComment::itemId));
        var visible = collections(reading, listed).stream().collect(byId());
        var authors = access.authors(reading, occurrences.values().stream().flatMap(List::stream));
        return new Shelf(
                visible,
                listed.stream()
                        .map(row -> {
                            var rows = Objects.requireNonNull(occurrences.get(row.itemId()));
                            var newest = rows.getFirst().occurred();
                            var edited = row.updated();
                            var parent = row.parent() == null ? null : ids.get(row.parent());
                            var collection = Long.toString(row.registration());
                            return new Shelved(
                                    reading.item(rows.getFirst()),
                                    authors,
                                    visible.containsKey(collection) ? collection : null,
                                    parent == null ? null : Long.toString(parent),
                                    row.title(),
                                    edited == null || edited.isBefore(newest) ? newest : edited,
                                    rows,
                                    open.getOrDefault(row.itemId(), List.of()));
                        })
                        .toList());
    }
}
