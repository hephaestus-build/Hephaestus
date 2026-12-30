package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders.Reader;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Listed;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.OpenComment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Window;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineDocumentDTO.OutlineCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineDocumentDTO.OutlineRevisionDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkSources;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
class OutlineWorkReader implements SourceActivityReader, WorkSources, PlaceReader {
    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;
    private final OutlineCollectionRepository collections;

    private record Access(Server server, Reader reader, Origin origin) {
        ItemRef item(Occurrence row) {
            return new ItemRef(
                    server.workspaceId(),
                    row.itemId(),
                    DocumentEvents.DOCUMENT,
                    row.documentId(),
                    null,
                    null,
                    server.connectionId(),
                    IntegrationKind.OUTLINE.name());
        }

        @Nullable
        Visible author(Occurrence row) {
            var id = row.creator();
            return id == null || id.isBlank() ? null : origin.person(id, null, row.creatorName(), null);
        }

        List<SourceOccurrenceDTO> history(List<Occurrence> rows) {
            return rows.stream()
                    .map(row -> {
                        var actor = row.actor();
                        return new SourceOccurrenceDTO(
                                row.kind(),
                                row.occurred(),
                                actor == null ? null : origin.person(actor, null, row.actorName(), null),
                                null);
                    })
                    .toList();
        }
    }

    private Optional<Access> access(long workspace, long account, @Nullable String source) {
        return sources.active(workspace).stream()
                .filter(server -> server.origin() != null)
                .filter(server ->
                        source == null || Long.toString(server.connectionId()).equals(source))
                .findFirst()
                .flatMap(server -> viewers.viewer(workspace, account, server)
                        .map(reader -> new Access(
                                server,
                                reader,
                                Origin.connection(
                                        server.connectionId(), IntegrationKind.OUTLINE, server.serverUrl()))));
    }

    private static final int EVERYTHING = Integer.MAX_VALUE;

    private List<Occurrence> rows(Access access, long item, int items) {
        var server = access.server();
        var allowed = viewers.permittedSubjects(
                server, documents.subjects(server.workspaceId(), server, access.reader(), item));
        return documents.occurrences(
                server.workspaceId(),
                server,
                access.reader(),
                item,
                allowed.toArray(String[]::new),
                new Window(null, null, false, null, 0, items, List.of()));
    }

    private List<Occurrence> rows(Access access, long item, @Nullable Query query) {
        if (query == null) return rows(access, item, 1);
        var server = access.server();
        var reader = access.reader();
        var subjects = documents.subjects(server.workspaceId(), server, reader, item);
        var allowed = viewers.permittedSubjects(server, subjects);
        var team = query.team();
        var selected = team == null
                ? List.<String>of()
                : List.copyOf(viewers.teamSubjects(server, allowed, team.accountIds()));
        if (team != null && selected.isEmpty()) return List.of();
        var before = query.before();
        var window = new Window(
                query.range().from(),
                query.range().to(),
                query.own(),
                before == null ? null : before.at(),
                before == null ? 0 : before.itemId(),
                query.limit(),
                selected);
        return documents.occurrences(
                server.workspaceId(), server, reader, item, allowed.toArray(String[]::new), window);
    }

    @Override
    public Set<IntegrationKind> kinds() {
        return Set.of(IntegrationKind.OUTLINE);
    }

    @Override
    public List<Place> places(long workspaceId, long accountId) {
        return access(workspaceId, accountId, null).stream()
                .flatMap(grant -> places(grant).stream())
                .toList();
    }

    /**
     * @param updatedAt when everything in it was last read; null if that did not happen yet
     * @param complete whether everything in it was read once
     */
    record Collected(
            Visible reference, boolean archived, @Nullable Instant updatedAt, boolean complete) {}

    // A document can be withheld for its writers. A collection with no other document is then not named either.
    private List<Collected> collections(Access access, List<Listed> shown) {
        var server = access.server();
        var readable = shown.stream().map(Listed::registration).collect(Collectors.toSet());
        return collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId()).stream()
                .filter(collection -> readable.contains(collection.getId()))
                .map(collection -> new Collected(
                        access.origin().collection(Long.toString(collection.getId()), collection.getName(), false),
                        collection.getArchivedAt() != null,
                        collection.getDocumentsSyncedAt(),
                        collection.getSyncStatus() == OutlineCollection.SyncStatus.COMPLETE))
                .sorted(Comparator.comparing((Collected collection) -> Objects.requireNonNullElse(
                                collection.reference().title(), ""))
                        .thenComparing(collection -> collection.reference().id()))
                .toList();
    }

    private List<Place> places(Access access) {
        var server = access.server();
        var origin = access.origin();
        var shown = collections(access, listed(access, occurrences(access)));
        if (shown.isEmpty()) return List.of();
        var top = PlaceReader.key(IntegrationKind.OUTLINE, "workspace", server.connectionId());
        var result = new ArrayList<Place>();
        var read = new ArrayList<Coverage>();
        for (var collection : shown) {
            var coverage = new Coverage(null, collection.updatedAt(), collection.complete(), null);
            read.add(coverage);
            result.add(new Place(
                    PlaceReader.key(
                            IntegrationKind.OUTLINE,
                            "collection",
                            collection.reference().id()),
                    top,
                    "COLLECTION",
                    collection.reference(),
                    List.of(origin),
                    coverage,
                    false));
        }
        result.addFirst(
                new Place(top, null, "WORKSPACE", origin.tool(null, false), List.of(origin), Coverage.of(read), false));
        return result;
    }

    @Override
    public List<Person> people(long workspaceId, long accountId) {
        var grant = access(workspaceId, accountId, null);
        if (grant.isEmpty()) return List.of();
        var access = grant.get();
        var names = new LinkedHashMap<String, @Nullable String>();
        for (var row : rows(access, 0, EVERYTHING)) {
            if (row.creator() != null && !row.creator().isBlank()) names.putIfAbsent(row.creator(), row.creatorName());
            if (row.actor() != null) names.putIfAbsent(row.actor(), row.actorName());
        }
        var accounts = viewers.accounts(access.server(), names.keySet());
        return names.entrySet().stream()
                .map(person -> new Person(
                        PlaceReader.key(IntegrationKind.OUTLINE, "account", person.getKey()),
                        access.origin().person(person.getKey(), null, person.getValue(), null),
                        false,
                        accounts.get(person.getKey())))
                .toList();
    }

    @Override
    public List<Origin> forMember(long workspaceId, long accountId) {
        return access(workspaceId, accountId, null)
                .filter(grant -> !rows(grant, 0, null).isEmpty())
                .map(Access::origin)
                .stream()
                .toList();
    }

    @Override
    public List<Entry> activity(Query query) {
        var grant = access(query.workspaceId(), query.accountId(), query.source());
        if (grant.isEmpty()) return List.of();
        var access = grant.get();
        var grouped = rows(access, 0, query).stream()
                .collect(Collectors.groupingBy(Occurrence::itemId, LinkedHashMap::new, Collectors.toList()));
        return grouped.values().stream()
                .map(rows -> {
                    var first = rows.getFirst();
                    var entry = new Entry(
                            access.item(first),
                            access.author(first),
                            access.history(rows),
                            Long.toString(first.revision()));
                    var last = entry.occurrences().getFirst();
                    return "REVISED".equals(last.kind()) && last.actor() != null && !query.daily()
                            ? entry.withFacts(new Facts(null, null, last.actor(), null))
                            : entry;
                })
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
            String collection,
            @Nullable String parent,
            @Nullable String title,
            Instant updated,
            List<Occurrence> rows,
            List<OpenComment> open) {}

    /** @param collections by id, in the order of their names */
    record Shelf(Origin origin, Map<String, Collected> collections, List<Shelved> documents) {}

    /**
     * Every document that the reader may list, from one admission. Empty if they may read no collection.
     * Lists and numbers are taken from this alone.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Shelf> shelf(long workspaceId, long accountId) {
        return access(workspaceId, accountId, null)
                .map(this::shelf)
                .filter(shelf -> !shelf.collections().isEmpty());
    }

    private Map<Long, List<Occurrence>> occurrences(Access access) {
        return rows(access, 0, EVERYTHING).stream()
                .collect(Collectors.groupingBy(Occurrence::itemId, LinkedHashMap::new, Collectors.toList()));
    }

    private List<Listed> listed(Access access, Map<Long, List<Occurrence>> occurrences) {
        var server = access.server();
        return documents.listed(server.workspaceId(), server, access.reader(), 0).stream()
                .filter(row -> occurrences.containsKey(row.itemId()))
                .toList();
    }

    private Shelf shelf(Access access) {
        var server = access.server();
        var reader = access.reader();
        var occurrences = occurrences(access);
        var listed = listed(access, occurrences);
        var ids = listed.stream().collect(Collectors.toMap(Listed::nativeId, Listed::itemId));
        var comments = documents.openComments(server.workspaceId(), server, reader, 0);
        var permitted = viewers.permittedSubjects(
                server, comments.stream().map(OpenComment::author).distinct().toList());
        var open = comments.stream()
                .filter(comment -> permitted.contains(comment.author()))
                .collect(Collectors.groupingBy(OpenComment::itemId));
        var collections = collections(access, listed).stream()
                .collect(Collectors.toMap(
                        collection -> collection.reference().id(),
                        Function.identity(),
                        (first, second) -> first,
                        LinkedHashMap::new));
        return new Shelf(
                access.origin(),
                collections,
                listed.stream()
                        .map(row -> {
                            var rows = Objects.requireNonNull(occurrences.get(row.itemId()));
                            var newest = rows.getFirst().occurred();
                            var edited = row.updated();
                            var parent = row.parent() == null ? null : ids.get(row.parent());
                            return new Shelved(
                                    access.item(rows.getFirst()),
                                    Long.toString(row.registration()),
                                    parent == null ? null : Long.toString(parent),
                                    row.title(),
                                    edited == null || edited.isBefore(newest) ? newest : edited,
                                    rows,
                                    open.getOrDefault(row.itemId(), List.of()));
                        })
                        .toList());
    }

    /** Rechecks this exact document, collection and revision, and shows only parts whose authors permit it. */
    public Optional<OutlineDocumentDTO> document(
            ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        if (!IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                || !DocumentEvents.DOCUMENT.equals(item.kind())
                || item.parentId() != null
                || item.sourceId() == null
                || revision == null
                || !"AVAILABLE".equals(reference.availability())
                || !reference.id().equals(Long.toString(item.itemId()))
                || !reference.kind().equals(item.kind().value())
                || !(reference.place() instanceof ProviderReference.VisiblePlace place)
                || !"AVAILABLE".equals(place.availability())
                || !place.origin().equals(reference.origin())) return Optional.empty();
        var grant = access(item.workspaceId(), accountId, reference.origin().sourceKey())
                .filter(value -> value.origin().equals(reference.origin()));
        if (grant.isEmpty()) return Optional.empty();
        var access = grant.get();
        var rows = rows(access, item.itemId(), null);
        if (rows.isEmpty()) return Optional.empty();
        var first = rows.getFirst();
        if (!access.item(first).equals(item)
                || !revision.equals(Long.toString(first.revision()))
                || !place.id().equals(Long.toString(first.registration()))) return Optional.empty();
        return documents
                .content(item.workspaceId(), access.server(), access.reader(), item.itemId(), first)
                .map(content -> new OutlineDocumentDTO(
                        content.body(),
                        access.author(first),
                        first.published(),
                        content.icon(),
                        content.color(),
                        comments(access, first),
                        revisions(access, rows),
                        access.history(rows)));
    }

    private List<OutlineCommentDTO> comments(Access access, Occurrence first) {
        var server = access.server();
        var rows = documents.comments(server.workspaceId(), server, access.reader(), first.itemId(), first);
        if (rows.isEmpty()) return List.of();
        var subjects = rows.stream()
                .flatMap(c -> Stream.of(c.author(), c.resolver()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var permitted = viewers.permittedSubjects(server, subjects);
        var visible = rows.stream()
                .filter(c ->
                        permitted.contains(c.author()) && (c.resolver() == null || permitted.contains(c.resolver())))
                .toList();
        var roots = visible.stream()
                .filter(c -> c.parent() == null)
                .map(Comment::id)
                .collect(Collectors.toSet());
        var origin = access.origin();
        return visible.stream()
                .filter(c -> c.parent() == null || roots.contains(c.parent()))
                .map(c -> new OutlineCommentDTO(
                        c.id(),
                        c.parent(),
                        origin.person(c.author(), null, null, null),
                        c.created(),
                        c.updated(),
                        EvidenceReader.plain(c.body()),
                        c.anchor() == null ? null : EvidenceReader.plain(c.anchor()),
                        c.resolved(),
                        c.resolver() == null ? null : origin.person(c.resolver(), null, null, null)))
                .toList();
    }

    private static List<OutlineRevisionDTO> revisions(Access access, List<Occurrence> rows) {
        return rows.stream()
                .filter(row -> "REVISED".equals(row.kind()) && !row.eventId().isBlank())
                .map(row -> new OutlineRevisionDTO(
                        row.eventId(),
                        access.origin().person(Objects.requireNonNull(row.actor()), null, row.actorName(), null),
                        row.occurred()))
                .toList();
    }

    record Target(Outline.Access grant, String subject, String document, long registration, long version) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Target> comparison(long workspace, long account, long item, UUID from, UUID to) {
        if (item <= 0 || from.equals(to)) return Optional.empty();
        return access(workspace, account, null).flatMap(access -> {
            var rows = rows(access, item, null);
            var ids = rows.stream()
                    .filter(row -> "REVISED".equals(row.kind()))
                    .map(Occurrence::eventId)
                    .collect(Collectors.toSet());
            if (!ids.contains(from.toString()) || !ids.contains(to.toString())) return Optional.empty();
            var first = rows.getFirst();
            return documents
                    .content(workspace, access.server(), access.reader(), item, first)
                    .flatMap(content -> sources.access(workspace)
                            .filter(grant ->
                                    grant.connectionId() == access.server().connectionId()
                                            && grant.grant().credentialGeneration()
                                                    == access.reader().credential()
                                            && grant.grant().lifecycleGeneration()
                                                    == access.reader().lifecycle())
                            .map(grant -> new Target(
                                    grant,
                                    content.subject(),
                                    content.nativeId(),
                                    first.registration(),
                                    first.version())));
        });
    }
}
