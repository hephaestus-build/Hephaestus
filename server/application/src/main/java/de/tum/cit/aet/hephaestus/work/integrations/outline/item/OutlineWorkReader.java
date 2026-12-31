package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.AccessSources;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.PersonAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineAccess.Access;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineDocumentDTO.OutlineCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineDocumentDTO.OutlineRevisionDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkSources;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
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
class OutlineWorkReader implements SourceActivityReader, WorkSources, PlaceReader, WorkActivityReader {
    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;
    private final OutlineCollectionRepository collections;
    private final OutlineAccess reading;
    private final OutlineShelves shelves;
    private final Clock clock;

    /** An older list of who can open a collection is not shown: the answer is then that it is not known. */
    private static final Duration ACCESS_SOURCES_MAX_AGE = Duration.ofDays(7);

    /** The order of the rows of one connection, so that the entries of several connections make one page. */
    private static final Comparator<Entry> NEWEST_FIRST = Comparator.comparing(
                    (Entry entry) -> entry.occurrences().getFirst().occurredAt())
            .thenComparingLong(entry -> entry.item().itemId())
            .reversed();

    @Override
    public Set<IntegrationKind> kinds() {
        return Set.of(IntegrationKind.OUTLINE);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Place> places(long workspaceId, long accountId) {
        return reading.of(workspaceId, accountId, null).stream()
                .flatMap(grant -> places(grant).stream())
                .toList();
    }

    private List<Place> places(Access access) {
        var server = access.server();
        var origin = access.origin();
        var shown = shelves.collections(access);
        if (shown.isEmpty()) return List.of();
        var top = PlaceReader.key(IntegrationKind.OUTLINE, "workspace", server.connectionId());
        var result = new ArrayList<Place>();
        var read = new ArrayList<Coverage>();
        var groups = new LinkedHashMap<String, String>();
        var listed = listed(server, access.reader().now());
        for (var collection : shown) {
            var accessSources = listed.get(PlaceReader.key(
                    IntegrationKind.OUTLINE,
                    "collection",
                    collection.reference().id()));
            if (accessSources != null) accessSources.groups().forEach(group -> groups.put(group.id(), group.name()));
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
                    accessSources != null));
        }
        // Only a group that a collection of the reader names. Outline shows such a group to who can open the
        // collection.
        groups.forEach((id, name) -> result.add(new Place(
                groupKey(server, id),
                top,
                "GROUP",
                new Visible(
                        "AVAILABLE",
                        id,
                        "docs.group",
                        origin,
                        new Noun("group", "groups"),
                        null,
                        name,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                List.of(origin),
                null,
                true)));
        result.addFirst(
                new Place(top, null, "WORKSPACE", origin.tool(null, false), List.of(origin), Coverage.of(read), false));
        return result;
    }

    private static String groupKey(Server server, String group) {
        return PlaceReader.key(IntegrationKind.OUTLINE, "group", server.connectionId(), group);
    }

    /** By the key of the collection. A collection without a complete list, or with one too old to show, has no entry. */
    private Map<String, AccessSources> listed(Server server, Instant now) {
        var oldest = now.minus(ACCESS_SOURCES_MAX_AGE);
        var listed = new LinkedHashMap<String, AccessSources>();
        for (OutlineCollection collection :
                collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId())) {
            var accessSources = collection.getAccessSources();
            var listedAt = collection.getAccessSourcesListedAt();
            if (accessSources != null && listedAt != null && !listedAt.isBefore(oldest))
                listed.put(PlaceReader.key(IntegrationKind.OUTLINE, "collection", collection.getId()), accessSources);
        }
        return listed;
    }

    @Override
    public List<Member> members(long workspaceId, Collection<Place> places) {
        return members(workspaceId, places, null);
    }

    @Override
    public List<Member> ownMemberships(long workspaceId, Collection<Place> places, long accountId) {
        return members(workspaceId, places, accountId);
    }

    /**
     * The stored lists name only people who linked their Outline account. Somebody whose link ended since the list has
     * no account here any more and is left out. The members of a group are the same in each collection that names it.
     */
    private List<Member> members(long workspaceId, Collection<Place> places, @Nullable Long only) {
        var keys = places.stream().map(Place::key).collect(Collectors.toSet());
        var now = clock.instant();
        var result = new ArrayList<Member>();
        for (var server : reading.servers(workspaceId).toList()) {
            var origin = OutlineAccess.origin(server);
            var listed = listed(server, now);
            var accounts = viewers.accounts(
                    server,
                    listed.values().stream()
                            .flatMap(accessSources -> accessSources.people().stream())
                            .map(PersonAccessSource::subject)
                            .collect(Collectors.toSet()));
            var inGroup = new HashSet<List<String>>();
            listed.forEach((collection, accessSources) -> {
                for (var entry : accessSources.people()) {
                    Long account = accounts.get(entry.subject());
                    if (account == null || (only != null && !only.equals(account))) continue;
                    var person = new Person(
                            PlaceReader.key(IntegrationKind.OUTLINE, "account", entry.subject()),
                            origin.person(entry.subject(), null, null, null),
                            false,
                            account);
                    String group = entry.group() == null ? null : groupKey(server, entry.group());
                    if (keys.contains(collection))
                        result.add(new Member(
                                collection,
                                person,
                                entry.permission(),
                                group == null ? MembershipOrigin.DIRECT : MembershipOrigin.INVITED,
                                group,
                                null));
                    if (group != null && keys.contains(group) && inGroup.add(List.of(group, entry.subject())))
                        result.add(new Member(group, person, null, MembershipOrigin.DIRECT, null, null));
                }
            });
        }
        return result;
    }

    @Override
    public List<Person> people(long workspaceId, long accountId) {
        return reading.of(workspaceId, accountId, null).stream()
                .flatMap(access -> people(access).stream())
                .toList();
    }

    private List<Person> people(Access access) {
        var names = new LinkedHashMap<String, @Nullable String>();
        for (var row : reading.rows(access, 0, OutlineAccess.EVERYTHING)) {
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
        return reading.of(workspaceId, accountId, null).stream()
                .filter(grant -> !reading.rows(grant, 0, null).isEmpty())
                .map(Access::origin)
                .toList();
    }

    @Override
    public List<Entry> activity(Query query) {
        return reading.of(query.workspaceId(), query.accountId(), query.source()).stream()
                .flatMap(access -> activity(access, query).stream())
                .sorted(NEWEST_FIRST)
                .limit(query.limit())
                .toList();
    }

    private List<Entry> activity(Access access, Query query) {
        var grouped = reading.rows(access, 0, query).stream()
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
        var found = reading.servers(workspaceId)
                .map(server -> activity(workspaceId, accountId, server, from, to))
                .toList();
        return new Found(
                found.stream().flatMap(one -> one.events().stream()).toList(),
                found.stream().flatMap(one -> one.incomplete().stream()).collect(Collectors.toSet()));
    }

    private Found activity(long workspaceId, long accountId, Server server, Instant from, Instant to) {
        var grant = reading.granted(workspaceId, accountId, server);
        // Hephaestus cannot say here whether the reader has no account in the tool or its access could not be proven.
        if (grant.isEmpty()) return new Found(List.of(), Set.of(OutlineAccess.origin(server)));
        var access = grant.get();
        boolean stale = collections.hasStaleReaders(
                workspaceId, access.server().connectionId(), access.reader().since());
        var rows = reading.rows(
                access,
                0,
                new Query(
                        workspaceId, accountId, new TimeRange(from, to), false, null, null, OutlineAccess.EVERYTHING));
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
        var grant = reading.of(item.workspaceId(), accountId, reference.origin().sourceKey()).stream()
                .filter(value -> value.origin().equals(reference.origin()))
                .findFirst();
        if (grant.isEmpty()) return Optional.empty();
        var access = grant.get();
        var rows = reading.rows(access, item.itemId(), null);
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
        return reading.of(workspace, account, null).stream()
                .flatMap(access -> comparison(access, item, from, to).stream())
                .findFirst();
    }

    private Optional<Target> comparison(Access access, long item, UUID from, UUID to) {
        long workspace = access.server().workspaceId();
        var rows = reading.rows(access, item, null);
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
