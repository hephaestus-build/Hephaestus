package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.LinkedAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.DocumentAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineAccess.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineAccess.Authors;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentDTO.OutlineCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentDTO.OutlineRevisionDTO;
import de.tum.cit.aet.hephaestus.context.queries.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import java.time.Clock;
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
class OutlineWorkReader
        implements WorkDetailReader, SourceActivityReader, WorkSources, PlaceReader, WorkActivityReader {
    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;
    private final OutlineDocumentRepository permissions;
    private final OutlineCollectionRepository collections;
    private final OutlineAccess reading;
    private final OutlineShelves shelves;
    private final Clock clock;

    private final OutlineMembershipRepository listings;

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
        var ids = shown.stream().map(c -> Long.valueOf(c.reference().id())).toList();
        var listed = new HashSet<Long>();
        for (var group : listings.groups(server, ids, access.reader().now())) {
            listed.add(group.collection());
            if (group.id() != null && group.name() != null) groups.put(group.id(), group.name());
        }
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
                    listed.contains(Long.valueOf(collection.reference().id()))));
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
            var ids = places.stream()
                    .filter(place -> "COLLECTION".equals(place.kind())
                            && place.connections().contains(origin))
                    .map(place -> Long.valueOf(place.reference().id()))
                    .toList();
            var listed = listings.members(server, ids, now);
            var accounts = viewers.links(
                    server,
                    listed.stream()
                            .map(OutlineMembershipRepository.Member::subject)
                            .collect(Collectors.toSet()));
            var inGroup = new HashSet<List<String>>();
            for (var entry : listed) {
                var collection = PlaceReader.key(IntegrationKind.OUTLINE, "collection", entry.collection());
                var link = accounts.get(entry.subject());
                if (link == null || (only != null && only != link.accountId())) continue;
                var person = person(origin, entry.subject(), null, link);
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
        var links = viewers.links(access.server(), names.keySet());
        return names.entrySet().stream()
                .map(entry -> person(access.origin(), entry.getKey(), entry.getValue(), links.get(entry.getKey())))
                .toList();
    }

    /** Two connections can name one link. Two servers can use the same subject for different people. */
    private static Person person(Origin origin, String subject, @Nullable String name, @Nullable LinkedAccount link) {
        var id = Authors.id(origin, subject, link);
        return new Person(
                PlaceReader.key(IntegrationKind.OUTLINE, "account", id),
                origin.person(id, null, name, null),
                false,
                link == null ? null : link.accountId());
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
        var authors = reading.authors(access, grouped.values().stream().flatMap(List::stream));
        return grouped.values().stream()
                .map(rows -> {
                    var first = rows.getFirst();
                    var entry = new Entry(
                            access.item(first),
                            authors.author(first),
                            authors.history(rows),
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
        var accounts = viewers.links(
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
    private static @Nullable Person person(Access access, Occurrence row, Map<String, LinkedAccount> accounts) {
        var actor = row.actor();
        return actor == null ? null : person(access.origin(), actor, row.actorName(), accounts.get(actor));
    }

    @Override
    public Optional<Detail> detail(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        return document(item, accountId, reference, revision)
                .map(document -> new Detail(document.history(), false, null, null, null));
    }

    /** Rechecks this exact document, collection and revision, and shows only parts whose authors permit it. */
    public Optional<OutlineDocumentDTO> document(
            ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        if (!IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                || !DocumentEvents.DOCUMENT.equals(item.kind())
                || item.connectionId() == null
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
        var authors = reading.authors(access, rows.stream());
        return documents
                .content(item.workspaceId(), access.server(), access.reader(), item.itemId(), first)
                .map(content -> new OutlineDocumentDTO(
                        content.body(),
                        authors.author(first),
                        first.published(),
                        content.icon(),
                        content.color(),
                        comments(access, first),
                        revisions(authors, rows),
                        authors.history(rows)));
    }

    private List<OutlineCommentDTO> comments(Access access, Occurrence first) {
        var server = access.server();
        var visible = reading.comments(access, first);
        var subjects = visible.stream()
                .flatMap(c -> Stream.of(c.author(), c.resolver()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var authors = new Authors(access.origin(), viewers.links(server, subjects));
        return visible.stream()
                .map(c -> new OutlineCommentDTO(
                        c.id(),
                        c.parent(),
                        authors.reference(c.author(), c.authorName()),
                        c.created(),
                        c.updated(),
                        EvidenceReader.plain(c.body()),
                        c.anchor() == null ? null : EvidenceReader.plain(c.anchor()),
                        c.resolved(),
                        c.resolver() == null ? null : authors.reference(c.resolver(), null)))
                .toList();
    }

    private static List<OutlineRevisionDTO> revisions(Authors authors, List<Occurrence> rows) {
        return rows.stream()
                .filter(row -> "REVISED".equals(row.kind()) && !row.eventId().isBlank())
                .map(row -> new OutlineRevisionDTO(
                        row.eventId(),
                        authors.reference(Objects.requireNonNull(row.actor()), row.actorName()),
                        row.occurred()))
                .toList();
    }

    record Target(Outline.Access grant, DocumentAccess access, long registration) {}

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
        return permissions
                .documentAccess(workspace, access.server(), access.reader(), first.documentId(), false)
                .filter(row -> row.version() == first.version() && row.revision() == first.revision())
                .flatMap(row -> sources.access(workspace, access.server().connectionId())
                        .filter(grant -> grant.grant().credentialGeneration()
                                        == access.reader().credential()
                                && grant.grant().lifecycleGeneration()
                                        == access.reader().lifecycle())
                        .map(grant -> new Target(grant, row, first.registration())));
    }
}
