package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Hit;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Selection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Stored;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineAccess.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineParts.Scope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class OutlineParts implements ItemParts<Scope> {
    public record Scope(AccessRule.Reader reader, AccessRule.Request request) implements AccessRule.AccessParameters {
        @Override
        public long workspaceId() {
            return reader.workspaceId();
        }

        @Override
        public long connectionId() {
            return reader.connectionId();
        }
    }

    private static final String DOCUMENT = DocumentEvents.DOCUMENT.value();
    /** A comment changes while the document stays in its revision. */
    private static final Set<PartType> OWN_VERSION = Set.of(PartType.COMMENT);

    private static final Map<String, Kind> KINDS = Map.of(
            DOCUMENT,
            new Kind(
                    "document",
                    "An Outline collection contains documents. Read the current text and check the comments before answering. A saved revision is a version of the document.",
                    "Find words in the title or text, or part of a collection name you can see. Leave the filter empty to list documents.",
                    Map.of(
                            PartType.TEXT,
                            Declared.text("The Markdown text at this revision."),
                            PartType.COMMENT,
                            Declared.text(
                                            "One comment or reply. A comment on a passage is about those words of the text.")
                                    .own()
                                    .written(),
                            PartType.ATTACHMENT,
                            new Declared(
                                    "One image or file that the text refers to, by its ID at this revision.",
                                    Set.of(),
                                    false,
                                    false)),
                    Map.of(
                            "links",
                            "Follow document links. In the other direction, find documents that link here.",
                            "parent",
                            "Find the parent document, or child documents in the other direction."),
                    List.of("Comments", "Previous revisions", "Attachments")));

    private final OutlineAccess reading;
    private final OutlineWorkRepository documents;
    private final OutlineReaders viewers;
    private final OutlineDocumentPermission permissions;
    private final ObjectProvider<ConnectionClients> clients;
    private final TransactionOperations transactions;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!address.is(PartType.ATTACHMENT)
                || address.version().isEmpty()
                || address.partKey().isEmpty()) return Gap.REFUSED;
        var before = transactions.execute(status -> open(access, address));
        if (!(before instanceof Content selected) || selected.value().parts().size() != 1) return Gap.REFUSED;
        var part = selected.value().parts().getFirst();
        if (part.format() != ItemContent.Format.IMAGE) return Gap.UNSUPPORTED;
        var reader = access.parameters().reader();
        var client = clients.getObject().open(new Receiver(reader.workspaceId(), reader.connectionId()));
        return client.send(
                OutlineRequests.IMAGE,
                new OutlineRequests.Attachment(UUID.fromString(part.partKey()), reader.version()));
    }

    @Override
    public Map<String, Kind> kinds() {
        return KINDS;
    }

    @Override
    public boolean shareWithMembers() {
        return true;
    }

    private Optional<Access> grant(ItemAccess<Scope> access) {
        return grant(access, null);
    }

    private Optional<Access> grant(ItemAccess<Scope> access, @Nullable Address address) {
        var reader = access.parameters().reader();
        Stream<Access> candidates;
        if (reader.accountId() == 0) {
            if (!Set.of("SHARED", "REVIEW")
                            .contains(access.parameters().request().purpose())
                    || address == null) return Optional.empty();
            candidates = reading.servers(reader.workspaceId())
                    .filter(server -> server.connectionId() == reader.connectionId())
                    .flatMap(server -> viewers
                            .shared(reader.workspaceId(), server, Long.parseLong(address.item()))
                            .map(grant -> new Access(server, grant, OutlineAccess.origin(server)))
                            .stream());
        } else {
            candidates =
                    reading.of(reader.workspaceId(), reader.accountId(), Long.toString(reader.connectionId())).stream();
        }
        return candidates
                .filter(a -> reader.origin().equals(a.server().origin())
                        && reader.version().lifecycle() == a.reader().lifecycle()
                        && reader.version().credential() == a.reader().credential()
                        && reader.subjects().containsAll(a.reader().subjects()))
                .findFirst();
    }

    private List<Entry> entries(ItemAccess<Scope> access, Access grant, long item, @Nullable String slug) {
        if (item != 0
                && access.permitted()
                        .filter(ids -> !ids.contains(Long.toString(item)))
                        .isPresent()) return List.of();
        var server = grant.server();
        var allowed = viewers.permittedSubjects(
                server, documents.subjects(server.workspaceId(), server, grant.reader(), item));
        return documents
                .entries(server.workspaceId(), server, grant.reader(), item, allowed.toArray(String[]::new), slug)
                .stream()
                .filter(e -> access.permitted()
                        .map(ids -> ids.contains(Long.toString(e.item())))
                        .orElse(true))
                .toList();
    }

    private Optional<Entry> one(ItemAccess<Scope> access, Access grant, Address address) {
        if (!DOCUMENT.equals(address.kind())) return Optional.empty();
        var rows = entries(access, grant, Long.parseLong(address.item()), null);
        return rows.size() == 1 ? Optional.of(rows.getFirst()) : Optional.empty();
    }

    public Optional<Address> parse(ItemAccess<Scope> access, OutlineLinks.Destination destination) {
        return grant(access).flatMap(grant -> {
            var rows = entries(access, grant, 0, destination.slug());
            return rows.size() == 1
                    ? Optional.of(
                            destination.target(Long.toString(rows.getFirst().item())))
                    : Optional.empty();
        });
    }

    public Optional<String> slug(ItemAccess<Scope> access, Address address) {
        return grant(access).flatMap(g -> one(access, g, address)).map(Entry::slug);
    }

    /** A digest of all that this reader sees at the address. So what another reader sees is another projection. */
    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        if (!(readable(access, address, false) instanceof Content result)) return Optional.empty();
        var value = result.value();
        var digest = new CanonicalDigest()
                .add(address.partType().map(PartType::wire).orElse("item"))
                .add(value.version());
        new TreeMap<>(value.fields()).forEach((name, field) -> digest.add(name).add(field));
        for (var part : value.parts())
            digest.add(part.partKey()).add(part.format().name()).add(part.content());
        return Optional.of(digest.hex());
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        return readable(access, address, true);
    }

    private Answer readable(ItemAccess<Scope> access, Address address, boolean opens) {
        if (access.parameters().reader().accountId() == 0
                && address.version().isEmpty()
                && address.partType().filter(OWN_VERSION::contains).isEmpty()) return Gap.REFUSED;
        return selected(access, address, opens, true, false);
    }

    /** A document has no comments outside its threads. The stored comments are all that a session can have read. */
    @Override
    public Optional<Messages> messages(ItemAccess<Scope> access, Address address) {
        var grant = grant(access, address).orElse(null);
        if (grant == null) return Optional.empty();
        var entry = one(access, grant, address).orElse(null);
        var server = grant.server();
        var provider = server.serverId();
        var rows = entry == null ? List.<OutlineWorkRepository.Occurrence>of() : reading.rows(grant, entry.item(), 1);
        if (rows.isEmpty() || provider == null) return Optional.empty();
        var comments = reading.comments(grant, rows.getFirst());
        var resolved = comments.stream()
                .filter(row -> row.resolved() != null)
                .map(OutlineWorkRepository.Comment::id)
                .collect(Collectors.toSet());
        return Optional.of(new Messages(
                comments.stream()
                        .map(row -> new Posted(
                                address.item(),
                                Objects.requireNonNullElse(row.parent(), row.id()),
                                row.id(),
                                false,
                                PersonIdentity.of(provider, row.author(), server.providerTeamId()),
                                row.authorName(),
                                row.created(),
                                row.body(),
                                resolved.contains(Objects.requireNonNullElse(row.parent(), row.id()))))
                        .toList(),
                Set.of(address.item())));
    }

    /** The revisions that Work holds. No call to Outline is made for them. */
    @Override
    public Answer versions(ItemAccess<Scope> access, Address item) {
        return item.partType().isPresent() ? Gap.UNSUPPORTED : selected(access, item, true, true, true);
    }

    /**
     * @param opens whether somebody reads this part now. A list of documents only asks whether the part is visible
     * @param collection whether the answer for the document can name its collection
     * @param versions whether the answer for the document lists its saved revisions
     */
    private Answer selected(
            ItemAccess<Scope> access, Address address, boolean opens, boolean collection, boolean versions) {
        var grant = grant(access, address).orElse(null);
        if (grant == null) return Gap.REFUSED;
        var entry = one(access, grant, address).orElse(null);
        if (entry == null) return Gap.REFUSED;
        var server = grant.server();
        var rows = reading.rows(grant, entry.item(), 1);
        if (rows.isEmpty()) return Gap.UNAVAILABLE;
        var first = rows.getFirst();
        if (first.documentId() != entry.id() || first.revision() != entry.revision()) return Gap.UNAVAILABLE;
        var provider = Optional.ofNullable(server.serverId());
        if (provider.isEmpty()) return Gap.REFUSED;
        var writers = permissions.identities(server.workspaceId(), entry.id());
        var page = new OutlinePage(
                address.item(),
                Long.toString(entry.revision()),
                Set.copyOf(writers),
                provider.get(),
                server.providerTeamId());
        var stored = documents
                .stored(server.workspaceId(), server.connectionId(), first)
                .orElse(new Stored(null, null));
        if (opens && (stored.comments() == null || stored.revisions() == null))
            events.publishEvent(
                    new OutlineDocumentOpened(server.workspaceId(), server.connectionId(), first.documentId()));
        var type = address.partType().orElse(null);
        if (type == null) {
            var counts = new HashMap<PartType, Integer>();
            if (stored.comments() != null) counts.put(PartType.COMMENT, Math.toIntExact(stored.comments()));
            // Only a person who asks for themselves reads the name of a collection, and only if they can open it.
            boolean personal = collection
                    && access.parameters().reader().accountId() != 0
                    && "PERSONAL".equals(access.parameters().request().purpose());
            var document = page.document(address, entry.title(), personal ? entry.collection() : null, counts);
            return versions && document instanceof Content content
                    ? page.versions(content, rows, stored.revisions())
                    : document;
        }
        return switch (type.common()) {
            case COMMENT -> page.comments(address, reading.comments(grant, first), stored.comments());
            case TEXT, ATTACHMENT ->
                documents
                        .content(server.workspaceId(), server, grant.reader(), entry.item(), first)
                        .map(c -> page.text(
                                address, URI.create(access.parameters().reader().origin()), c.body()))
                        .orElse(Gap.UNAVAILABLE);
            case null, default -> Gap.UNSUPPORTED;
        };
    }

    /** The document in the revision that is there now, for the destination of a shared session. */
    public Optional<ItemContent> document(ItemAccess<Scope> access, String id) {
        var address = Address.item(DOCUMENT, id);
        // The shared destination binds this revision before PartReads can open any part of it.
        if (access.parameters().reader().accountId() == 0
                && !access.parameters().request().fields().isEmpty()) return Optional.empty();
        // Without the collection the version is the revision of the document.
        return selected(access, address, false, false, false) instanceof Content content
                ? Optional.of(content.value())
                : Optional.empty();
    }

    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return listing(access, "").stream()
                .flatMap(query -> query.page(offset, limit).stream())
                .flatMap(hit -> document(access, Long.toString(hit.item())).stream())
                .toList();
    }

    public long count(ItemAccess<Scope> access) {
        return listing(access, "").map(Listing::count).orElse(0L);
    }

    private Optional<Listing> listing(ItemAccess<Scope> access, String filter) {
        return grant(access).map(grant -> new Listing(grant, new Selection(access.permitted()), filter));
    }

    private final class Listing {
        private final Access grant;
        private final Selection selection;
        private final String filter;
        private final String[] allowed;

        Listing(Access grant, Selection selection, String filter) {
            this.grant = grant;
            this.selection = selection;
            this.filter = filter;
            var server = grant.server();
            var subjects = filter.isBlank()
                    ? documents.subjects(server.workspaceId(), server, grant.reader(), 0)
                    : documents.matchingWriters(server.workspaceId(), server, grant.reader(), selection, filter);
            allowed = viewers.permittedSubjects(server, subjects).toArray(String[]::new);
        }

        List<Hit> page(int offset, int limit) {
            var server = grant.server();
            return filter.isBlank()
                    ? documents.browse(server.workspaceId(), server, grant.reader(), selection, allowed, offset, limit)
                    : documents.search(
                            server.workspaceId(), server, grant.reader(), selection, allowed, filter, offset, limit);
        }

        long count() {
            var server = grant.server();
            return documents.countVisible(server.workspaceId(), server, grant.reader(), selection, allowed);
        }
    }

    @Override
    public Matches find(List<ItemAccess<Scope>> imports, Find find) {
        var page = find.page();
        var items = new LinkedHashMap<Long, Located>();
        // One connection can skip directly. Across connections the same item counts only once.
        int skip = imports.size() == 1 ? 0 : page.offset();
        int size = page.limit() + 1;
        var ordered = imports.stream()
                .sorted(Comparator.comparingLong(a -> a.parameters().connectionId()))
                .toList();
        for (var access : ordered) {
            var query = listing(access, find.filter()).orElse(null);
            if (query == null) continue;
            int start = imports.size() == 1 ? page.offset() : 0;
            while (items.size() - skip < size) {
                var batch = query.page(start, size);
                for (var hit : batch) {
                    items.putIfAbsent(
                            hit.item(),
                            new Located(
                                    access.parameters().connectionId(),
                                    Address.item(DOCUMENT, Long.toString(hit.item()))
                                            .at(Long.toString(hit.revision()))));
                }
                if (batch.size() < size) break;
                start += size;
            }
            if (items.size() - skip >= size) break;
        }
        var rows = items.values().stream().skip(skip).limit(page.limit()).toList();
        var more = items.size() - skip > page.limit()
                ? Optional.of(new Page(page.offset() + page.limit(), page.limit()))
                : Optional.<Page>empty();
        return new Matches(rows, Optional.of(Gap.INCOMPLETE), more, Optional.empty());
    }

    private static Optional<Page> next(int size, Page page) {
        int offset = page.offset() + page.limit();
        return offset < size ? Optional.of(new Page(offset, page.limit())) : Optional.empty();
    }

    @Override
    public Candidates query(ItemAccess<Scope> access, Query query) {
        var page = query.page();
        if (query instanceof Find find) {
            var result = find(List.of(access), find);
            return new Candidates(
                    result.items().stream().map(Located::address).toList(),
                    result.gap(),
                    result.next(),
                    result.completeAt());
        }
        if (!(query instanceof Search search)) return gap(Gap.UNSUPPORTED);
        var root = search.root();
        // A search names the part type. Find looks into the text of all documents.
        if (root.partType().isEmpty()) return gap(Gap.UNSUPPORTED);
        if (!(open(access, root) instanceof Content content)) return gap(Gap.REFUSED);
        var value = content.value();
        var passages = new HashMap<Address, List<Set<PersonIdentity>>>();
        var items = new ArrayList<Address>();
        for (var part : value.parts()) {
            var address = root.part(part.partType(), part.partKey()).at(part.version());
            var match = search.text().isEmpty()
                    ? Optional.of(address)
                    : part.find(search.text()).map(address::at);
            if (match.isEmpty()) continue;
            items.add(match.get());
            passages.put(match.get(), List.of(content.authorsOf(part.ref())));
        }
        if (content.gap().isEmpty()
                && (page.offset() == 0 || root.version().isPresent())
                && page.offset() <= items.size()
                && items.size() - page.offset() <= page.limit()) {
            return new Candidates(
                            items.subList(page.offset(), items.size()),
                            Optional.empty(),
                            Optional.empty(),
                            Optional.of(value.version()))
                    .matching(passages);
        }
        return new Candidates(
                        items.stream().skip(page.offset()).limit(page.limit()).toList(),
                        Optional.of(Gap.INCOMPLETE),
                        next(items.size(), page),
                        Optional.empty())
                .matching(passages);
    }

    private static Candidates gap(Gap reason) {
        return Candidates.gap(reason);
    }
}
