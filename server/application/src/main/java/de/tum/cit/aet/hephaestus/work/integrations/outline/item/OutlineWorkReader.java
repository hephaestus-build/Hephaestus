package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders.Reader;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Window;
import de.tum.cit.aet.hephaestus.work.spi.DocumentDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.DocumentDetailDTO.DocumentCommentDTO;
import de.tum.cit.aet.hephaestus.work.spi.DocumentDetailDTO.DocumentRevisionDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.WorkDetailReader;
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
class OutlineWorkReader
        implements SourceActivityReader, WorkDetailReader, WorkSources, PlaceReader, WorkActivityReader {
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

    private List<Access> access(long workspace, long account, @Nullable String source) {
        return servers(workspace)
                .filter(server ->
                        source == null || Long.toString(server.connectionId()).equals(source))
                .flatMap(server -> granted(workspace, account, server).stream())
                .toList();
    }

    private Stream<Server> servers(long workspace) {
        return sources.active(workspace).stream().filter(server -> server.origin() != null);
    }

    private Optional<Access> granted(long workspace, long account, Server server) {
        return viewers.viewer(workspace, account, server).map(reader -> new Access(server, reader, origin(server)));
    }

    private static Origin origin(Server server) {
        return Origin.connection(server.connectionId(), IntegrationKind.OUTLINE, server.serverUrl());
    }

    private static final int EVERYTHING = Integer.MAX_VALUE;

    /** The order of the rows of one connection, so that the entries of several connections make one page. */
    private static final Comparator<Entry> NEWEST_FIRST = Comparator.comparing(
                    (Entry entry) -> entry.occurrences().getFirst().occurredAt())
            .thenComparingLong(entry -> entry.item().itemId())
            .reversed();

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

    private List<Place> places(Access access) {
        var server = access.server();
        var origin = access.origin();
        var readable = documents.registrations(server.workspaceId(), server, access.reader(), 0);
        var shown = collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId()).stream()
                .filter(collection -> readable.contains(collection.getId()))
                .toList();
        if (shown.isEmpty()) return List.of();
        var top = PlaceReader.key(IntegrationKind.OUTLINE, "workspace", server.connectionId());
        var result = new ArrayList<Place>();
        var read = new ArrayList<Coverage>();
        for (var collection : shown) {
            var coverage = new Coverage(
                    null,
                    collection.getDocumentsSyncedAt(),
                    collection.getSyncStatus() == OutlineCollection.SyncStatus.COMPLETE,
                    null);
            read.add(coverage);
            result.add(new Place(
                    PlaceReader.key(IntegrationKind.OUTLINE, "collection", collection.getId()),
                    top,
                    "COLLECTION",
                    origin.collection(Long.toString(collection.getId()), collection.getName(), false),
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
        return access(workspaceId, accountId, null).stream()
                .flatMap(access -> people(access).stream())
                .toList();
    }

    private List<Person> people(Access access) {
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
        return access(workspaceId, accountId, null).stream()
                .filter(grant -> !rows(grant, 0, null).isEmpty())
                .map(Access::origin)
                .toList();
    }

    @Override
    public List<Entry> activity(Query query) {
        return access(query.workspaceId(), query.accountId(), query.source()).stream()
                .flatMap(access -> activity(access, query).stream())
                .sorted(NEWEST_FIRST)
                .limit(query.limit())
                .toList();
    }

    private List<Entry> activity(Access access, Query query) {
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

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.OUTLINE.equals(tool);
    }

    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        var found = servers(workspaceId)
                .map(server -> activity(workspaceId, accountId, server, from, to))
                .toList();
        return new Found(
                found.stream().flatMap(one -> one.events().stream()).toList(),
                found.stream().flatMap(one -> one.incomplete().stream()).collect(Collectors.toSet()));
    }

    private Found activity(long workspaceId, long accountId, Server server, Instant from, Instant to) {
        var grant = granted(workspaceId, accountId, server);
        // Hephaestus cannot say here whether the reader has no account in the tool or its access could not be proven.
        if (grant.isEmpty()) return new Found(List.of(), Set.of(origin(server)));
        var access = grant.get();
        boolean stale = collections.hasStaleReaders(
                workspaceId, access.server().connectionId(), access.reader().since());
        var rows = rows(
                access, 0, new Query(workspaceId, accountId, new TimeRange(from, to), false, null, null, EVERYTHING));
        var accounts = viewers.accounts(
                access.server(),
                rows.stream().flatMap(row -> Stream.ofNullable(row.actor())).collect(Collectors.toSet()));
        return new Found(
                rows.stream()
                        .map(row -> new Event(
                                access.item(row),
                                access.origin(),
                                person(access, row, accounts),
                                row.kind(),
                                row.occurred()))
                        .toList(),
                stale ? Set.of(access.origin()) : Set.of());
    }

    /** Null for a publication: Outline does not say who clicked Publish. */
    private static @Nullable Person person(Access access, Occurrence row, Map<String, Long> accounts) {
        var actor = row.actor();
        return actor == null
                ? null
                : new Person(
                        PlaceReader.key(IntegrationKind.OUTLINE, "account", actor),
                        access.origin().person(actor, null, row.actorName(), null),
                        false,
                        accounts.get(actor));
    }

    @Override
    public Optional<Detail> detail(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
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
        var grant = access(item.workspaceId(), accountId, reference.origin().sourceKey()).stream()
                .filter(value -> value.origin().equals(reference.origin()))
                .findFirst();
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
                .map(content -> new Detail(
                        access.history(rows),
                        0,
                        null,
                        null,
                        new DocumentDetailDTO(
                                content.body(),
                                access.author(first),
                                first.published(),
                                revision,
                                content.icon(),
                                content.color(),
                                comments(access, first),
                                revisions(access, rows)),
                        null));
    }

    private List<DocumentCommentDTO> comments(Access access, Occurrence first) {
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
                .map(c -> new DocumentCommentDTO(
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

    private static List<DocumentRevisionDTO> revisions(Access access, List<Occurrence> rows) {
        return rows.stream()
                .filter(row -> "REVISED".equals(row.kind()) && !row.eventId().isBlank())
                .map(row -> new DocumentRevisionDTO(
                        row.eventId(),
                        access.origin().person(Objects.requireNonNull(row.actor()), null, row.actorName(), null),
                        row.occurred()))
                .toList();
    }

    record Target(Outline.Access grant, String subject, String document, long registration, long version) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Target> comparison(long workspace, long account, long item, UUID from, UUID to) {
        if (item <= 0 || from.equals(to)) return Optional.empty();
        return access(workspace, account, null).stream()
                .flatMap(access -> comparison(access, item, from, to).stream())
                .findFirst();
    }

    private Optional<Target> comparison(Access access, long item, UUID from, UUID to) {
        long workspace = access.server().workspaceId();
        var rows = rows(access, item, null);
        var ids = rows.stream()
                .filter(row -> "REVISED".equals(row.kind()))
                .map(Occurrence::eventId)
                .collect(Collectors.toSet());
        if (!ids.contains(from.toString()) || !ids.contains(to.toString())) return Optional.empty();
        var first = rows.getFirst();
        return documents
                .content(workspace, access.server(), access.reader(), item, first)
                .flatMap(content -> sources.access(workspace, access.server().connectionId())
                        .filter(grant -> grant.grant().credentialGeneration()
                                        == access.reader().credential()
                                && grant.grant().lifecycleGeneration()
                                        == access.reader().lifecycle())
                        .map(grant -> new Target(
                                grant, content.subject(), content.nativeId(), first.registration(), first.version())));
    }
}
