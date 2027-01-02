package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Query;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Shared;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;

/** One instance per authenticated binding. Never take the connection or audience from a tool argument. */
@NamedInterface(name = "integrations", propagate = false)
public final class PartReads<A extends AccessParameters> implements ItemParts.Authorized {
    private final ItemReads<ItemContent, ItemContent, A> reads;
    private final ItemParts<A> source;
    private final Map<String, Kind> kinds;
    private final ItemLinks<A> links;
    private final String purpose;
    private final String provider;
    private final AccessRule.Reader binding;
    private final Optional<Shared> shared;
    private final PersonAiChoices choices;

    public PartReads(
            Integration<?, ?, ?, A> integration, ItemReads.Grants grants, String purpose, PersonAiChoices choices) {
        this(integration, grants, purpose, choices, Optional.empty());
    }

    public PartReads(
            Integration<?, ?, ?, A> integration,
            ItemReads.Grants grants,
            String purpose,
            PersonAiChoices choices,
            Optional<Shared> shared) {
        this.choices = choices;
        this.shared = shared;
        provider = integration.connect().provider();
        binding = grants.check(new Request(purpose, Set.of()));
        reads = new ItemReads<>(
                new ItemReads.Grants() {
                    @Override
                    public AccessRule.Reader check(Request request) {
                        if (!binding.equals(grants.check(request))) throw new SecurityException("Reader changed");
                        return binding;
                    }

                    @Override
                    public Optional<Set<String>> liveRestriction(AccessRule.Reader reader, Request request) {
                        return grants.liveRestriction(reader, request);
                    }
                },
                integration.access(),
                integration.read());
        source = integration.read().parts();
        kinds = Map.copyOf(source.kinds());
        this.purpose = purpose;
        links = new ItemLinks<>(URI.create(binding.origin()), integration.read(), reads, this);
    }

    @Override
    public long workspaceId() {
        return binding.workspaceId();
    }

    @Override
    public long connectionId() {
        return binding.connectionId();
    }

    @Override
    public long accountId() {
        return binding.accountId();
    }

    @Override
    public String provider() {
        return provider;
    }

    @Override
    public Map<String, Kind> kinds() {
        return kinds;
    }

    @Override
    public String purpose() {
        return purpose;
    }

    @Override
    public Optional<Shared> shared() {
        return shared;
    }

    /** A shared session writes on the item. Its destination is the item in the version that is there now. */
    public Address destination(String kind, String item) {
        if (accountId() != 0 || !purpose.equals("SHARED") || shared.isPresent()) throw new SecurityException();
        var root = Address.item(kind, item);
        if (!declared(root)) throw new SecurityException();
        var current = reads.get(request(root), item)
                .filter(value -> value.item().equals(item))
                .orElseThrow(SecurityException::new);
        return checked(root.at(current.version()));
    }

    public Address reviewDestination(String kind, String item, String revision) {
        if (accountId() != 0 || !purpose.equals("REVIEW") || shared.isPresent()) throw new SecurityException();
        return checked(Address.item(kind, item).at(revision));
    }

    private Address checked(Address destination) {
        if (!declared(destination)) throw new SecurityException();
        return reads.read(request(destination), access -> {
            if (access.permitted()
                            .filter(ids -> !ids.contains(destination.item()))
                            .isPresent()
                    || source.restricted(access, destination)
                    || source.visibility(access, destination)
                            .filter(value -> !value.isBlank())
                            .isEmpty()) throw new SecurityException();
            return destination;
        });
    }

    /** The caller has matched the connection. Check the destination and the exact projection again. */
    public boolean visibleToItemReaders(Address destination, Address asked, String projection) {
        if (accountId() != 0
                || !Set.of("SHARED", "REVIEW").contains(purpose)
                || !declared(destination)
                || !declared(asked)) return false;
        var target = provided(asked);
        boolean sameItem =
                destination.kind().equals(target.kind()) && destination.item().equals(target.item());
        var kind = kinds.get(target.kind());
        if (kind == null
                || destination.version().isEmpty()
                // The fields of an item have their own version, as a part that changes on its own has.
                || (sameItem
                        && !destination.itemVersion().equals(target.itemVersion())
                        && target.partType()
                                .filter(type -> !kind.ownVersion(type))
                                .isPresent())) return false;
        var fields = new HashSet<>(request(destination).fields());
        fields.addAll(request(target).fields());
        return reads.read(
                new Request(purpose, fields),
                access -> access.permitted()
                                .map(ids -> ids.contains(destination.item()) && ids.contains(target.item()))
                                .orElse(true)
                        && source.visibility(access, destination)
                                .filter(value -> !value.isBlank())
                                .isPresent()
                        && source.visibility(access, target).equals(Optional.of(projection))
                        && !source.restricted(access, destination)
                        && !source.restricted(access, target)
                        && (sameItem || source.visibleToReadersOf(access, destination, target)));
    }

    /** Ask the connection that owns the destination. A channel can have readers outside its members. */
    public Optional<Set<Long>> audience(Address destination) {
        if (!declared(destination) || accountId() != 0) return Optional.empty();
        return reads.read(request(destination), access -> {
            if (access.permitted()
                            .filter(ids -> !ids.contains(destination.item()))
                            .isPresent()
                    || source.visibility(access, destination).isEmpty()) return Optional.empty();
            return source.audience(access, destination)
                    .map(Set::copyOf)
                    .filter(ids -> !ids.isEmpty() && ids.stream().allMatch(id -> id > 0));
        });
    }

    @Override
    public List<URI> references(URI source, String text) {
        if (!source.isAbsolute() || !links.matches(source)) return List.of();
        return links.links().references(links.origin(), source, text);
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI uri) {
        return links.destination(uri);
    }

    @Override
    public Optional<Address> match(URI uri) {
        return links.match(uri);
    }

    @Override
    public Optional<Address> resolve(URI uri) {
        return links.resolve(uri);
    }

    @Override
    public Optional<URI> link(Address target) {
        return links.link(target);
    }

    @Override
    public boolean covers(Address address) {
        return visibility(address).isPresent();
    }

    @Override
    public Optional<Kind> describe(Address address) {
        var before = visibility(address);
        if (before.isEmpty()) return Optional.empty();
        var kind = kinds.get(address.kind());
        if (kind == null) return Optional.empty();
        var root = address.root();
        var parts = new HashMap<PartType, ItemParts.Declared>();
        kind.parts().forEach((type, declared) -> {
            boolean own = declared.ownVersion()
                    || address.partType().filter(kind::ownVersion).isPresent();
            var listed = address.is(type) ? address.whole() : (own ? root.now() : root).parts(type);
            if (visibility(listed).isPresent()) parts.put(type, declared);
        });
        // A kind without parts is only its item. Another kind is nothing for a reader of none of its parts.
        if ((parts.isEmpty() && !kind.parts().isEmpty()) || !before.equals(visibility(address)))
            return Optional.empty();
        return Optional.of(kind.withParts(parts));
    }

    private boolean session() {
        return purpose.equals(accountId() == 0 ? "SHARED" : "PERSONAL");
    }

    private boolean declared(Address address) {
        var kind = kinds.get(address.kind());
        return kind != null && address.partType().map(kind.parts()::containsKey).orElse(true);
    }

    /** What the integration is asked for. It never sees a location: the framework cuts it out of the part. */
    private static Address provided(Address address) {
        return address.whole();
    }

    /** The access rule sees the part type that is read, and nothing for the item itself. */
    private Request request(Address address) {
        return new Request(
                purpose,
                provided(address).partType().map(type -> Set.of(type.wire())).orElse(Set.of()));
    }

    @Override
    public boolean confirmsReaders(Address address) {
        return declared(address)
                && reads.read(
                        request(address),
                        access -> access.permitted()
                                        .map(ids -> ids.contains(address.item()))
                                        .orElse(true)
                                && source.confirmsReaders(access, address));
    }

    @Override
    public Optional<String> visibility(Address asked) {
        if (!declared(asked)) return Optional.empty();
        var address = provided(asked);
        return reads.read(request(address), access -> {
            if (access.permitted().filter(ids -> !ids.contains(address.item())).isPresent()) return Optional.empty();
            var projection = source.visibility(access, address).filter(value -> !value.isBlank());
            if (accountId() != 0 || purpose.equals("WORK") || projection.isEmpty()) return projection;
            boolean workspace = !source.restricted(access, address) && source.workspaceVisible(access, address);
            return projection.filter(value -> shared.map(audience ->
                            audience.covers(connectionId(), address, value, workspace, source.shareWithMembers()))
                    .orElse(workspace));
        });
    }

    @Override
    public Optional<ItemContent> current(Address address) {
        if (!purpose.equals("VIEW")
                || accountId() <= 0
                || shared.isPresent()
                || address.partType().isPresent()
                || address.version().isPresent()
                || !declared(address)) return Optional.empty();
        var before = visibility(address);
        if (before.isEmpty()) return Optional.empty();
        return reads.get(request(address), address.item())
                .filter(value -> address.item().equals(value.item()))
                .filter(value -> before.equals(visibility(address.at(value.version()))));
    }

    @Override
    public Answer open(Address asked) {
        var kind = kinds.get(asked.kind());
        if (kind == null || !declared(asked)) return Gap.UNSUPPORTED;
        // A field can be large or cost a call of its own. So the integration sees which one is asked for.
        var address = asked.location().isPresent() ? provided(asked) : asked;
        var before = visibility(address);
        if (before.isEmpty()) return Gap.REFUSED;
        Answer answer;
        try {
            answer = reads.read(request(address), access -> source.open(access, address));
        } catch (ItemParts.AwayException away) {
            if (!session()) return Gap.UNAVAILABLE;
            throw away;
        }
        if (!(answer instanceof Content content)) return answer;
        var value = content.value();
        if (!address.item().equals(value.item())
                // The fields of an item have their own version. The integration compares that one.
                || (address.partType().isPresent()
                        && address.itemVersion()
                                .filter(v -> !v.equals(value.version()))
                                .isPresent())
                // A part can answer under another key than the one asked for: a renamed file has its new path.
                || value.parts().stream()
                        .anyMatch(part -> address.partType()
                                .filter(type -> !type.equals(part.partType()))
                                .isPresent())
                // The part that was asked for is the first. A node brings the nodes inside it.
                || (address.partKey().isPresent() && value.parts().isEmpty())) return Gap.UNAVAILABLE;
        if (!before.equals(visibility(address.at(value.version())))) return Gap.REFUSED;
        if (!(permitted(content.checked(kind)) instanceof Content checked)) return Gap.REFUSED;
        var parts = checked.value().parts();
        // Without the part that was asked for, what it brings is no answer.
        if (address.partKey().isPresent()
                && !parts.getFirst().ref().equals(value.parts().getFirst().ref())) return Gap.REFUSED;
        var field = asked.field().orElse(null);
        if (field != null) return field(checked, field, asked.partKey().isPresent());
        var location = asked.location().orElse(null);
        if (location == null) return checked;
        var passage = parts.getFirst().passage(location);
        if (passage.isEmpty()) return Gap.UNRESOLVED;
        return new Content(
                new ItemContent(value.item(), value.version(), List.of(passage.get())),
                checked.writers(),
                Set.of(),
                named(checked, passage.get()),
                checked.withheld(),
                checked.gap(),
                checked.missing());
    }

    /** The authors that the provider names for one part of what was opened, so a later read can ask them again. */
    private static Map<ItemContent.PartRef, Set<PersonIdentity>> named(Content opened, ItemContent.Part part) {
        var authors = opened.authorsOf(part.ref());
        return authors.isEmpty() ? Map.of() : Map.of(part.ref(), authors);
    }

    /** The owner with this field only: the item, or the part without its words. */
    private static Answer field(Content owner, String name, boolean ofPart) {
        var value = owner.value();
        if (!ofPart) {
            var found = value.fields().get(name);
            if (found == null) return Gap.UNRESOLVED;
            return new Content(
                    new ItemContent(value.item(), value.version(), Map.of(name, found), List.of(), Map.of()),
                    Set.of(),
                    owner.fieldAuthors(),
                    Map.of(),
                    false,
                    Optional.empty(),
                    Optional.empty());
        }
        var part = value.parts().getFirst();
        var found = part.fields().get(name);
        if (found == null) return Gap.UNRESOLVED;
        var only = new ItemContent.Part(
                part.partType(),
                part.partKey(),
                part.version(),
                part.format(),
                "",
                Map.of(name, found),
                part.by(),
                part.parent(),
                null,
                null,
                List.of());
        return new Content(
                new ItemContent(value.item(), value.version(), List.of(only)),
                Set.of(),
                Set.of(),
                named(owner, only),
                false,
                Optional.empty(),
                Optional.empty());
    }

    /** Only a page of Hephaestus shows the words of a person who chose No AI. Every other purpose can feed a model. */
    @Override
    public Set<PersonIdentity> refusing(Collection<PersonIdentity> authors) {
        return purpose.equals("VIEW") || authors.isEmpty() ? Set.of() : choices.refusing(authors);
    }

    /**
     * The item with its saved versions. They are asked for apart from the item, because a tool can need a call to list
     * them, and the answer for the item must need none.
     */
    @Override
    public Answer versions(Address asked) {
        var kind = kinds.get(asked.kind());
        if (kind == null || asked.partType().isPresent() || asked.field().isPresent()) return Gap.UNSUPPORTED;
        var address = asked.now();
        var before = visibility(address);
        if (before.isEmpty()) return Gap.REFUSED;
        var answer = reads.read(request(address), access -> source.versions(access, address));
        if (!(answer instanceof Content content)) return answer;
        var value = content.value();
        if (!address.item().equals(value.item()) || value.versions().isEmpty()) return Gap.UNAVAILABLE;
        return before.equals(visibility(address.at(value.version()))) ? permitted(content) : Gap.REFUSED;
    }

    /** Only a session asks for this: one that writes for every reader of the item, or that of one person. */
    @Override
    public Optional<ItemParts.Messages> messages(Address of) {
        if (!session() || !covers(of)) return Optional.empty();
        var kind = kinds.get(of.kind());
        if (kind == null || !kind.parts().containsKey(PartType.COMMENT)) return Optional.empty();
        var comments = Address.item(of.kind(), of.item()).parts(PartType.COMMENT);
        if (visibility(comments).isEmpty()) return Optional.empty();
        var found = reads.read(request(comments), access -> source.messages(access, comments));
        // Access can end while the tool answers.
        return found.filter(_ -> covers(of) && visibility(comments).isPresent()).map(this::permitted);
    }

    /** A message that is left out was not deleted, so its item is no longer complete. */
    private ItemParts.Messages permitted(ItemParts.Messages said) {
        var refusing =
                refusing(said.messages().stream().map(ItemParts.Posted::writer).collect(Collectors.toSet()));
        if (refusing.isEmpty()) return said;
        var complete = new HashSet<>(said.complete());
        said.messages().stream()
                .filter(message -> refusing.contains(message.writer()))
                .forEach(message -> complete.remove(message.item()));
        return new ItemParts.Messages(
                said.messages().stream()
                        .filter(message -> !refusing.contains(message.writer()))
                        .toList(),
                complete);
    }

    @Override
    public Answer permitted(Content stored) {
        return stored.without(refusing(stored.asked()));
    }

    @Override
    public ItemParts.ImageRead image(Address asked, Content opened) {
        var address = asked.whole();
        if (!declared(address)
                || address.version().isEmpty()
                || address.partKey().isEmpty()
                || address.partType().filter(PICTURED::contains).isEmpty()) return Gap.UNSUPPORTED;
        if (!address.item().equals(opened.value().item())) return Gap.UNAVAILABLE;
        // Only a part that this reader opened has an image here.
        var pictured = opened.value().part(address.part().orElseThrow()).orElse(null);
        if (pictured == null) return Gap.REFUSED;
        if (address.version()
                .filter(v -> v.equals(opened.value().version()) || v.equals(pictured.version()))
                .isEmpty()) return Gap.UNAVAILABLE;
        var before = visibility(address);
        // Nobody gets the image of a part whose author chose No AI.
        if (before.isEmpty()
                || !(permitted(opened) instanceof Content allowed)
                || allowed.value().part(pictured.ref()).isEmpty()) return Gap.REFUSED;
        var answer = reads.read(request(address), access -> source.image(access, address));
        return before.equals(visibility(address)) ? answer : Gap.REFUSED;
    }

    /** A picture is a form of a part, never a part. */
    public static final Set<PartType> PICTURED = Set.of(PartType.NODE, PartType.ATTACHMENT, PartType.FILE);

    @Override
    public Candidates find(Find find) {
        if (!kinds.containsKey(find.kind())) return gap(Gap.UNSUPPORTED);
        return candidates(find, new Request(purpose, Set.of()));
    }

    @Override
    public Candidates search(Search search) {
        var root = search.root();
        if (!declared(root)) return gap(Gap.UNSUPPORTED);
        var before = visibility(root);
        if (before.isEmpty()) return gap(Gap.REFUSED);
        var page = candidates(search, request(root));
        return before.equals(visibility(root)) ? page : gap(Gap.REFUSED);
    }

    private Candidates candidates(Query query, Request request) {
        Candidates page;
        try {
            page = reads.read(request, access -> source.query(access, query));
        } catch (ItemParts.AwayException away) {
            return gap(Gap.UNAVAILABLE);
        }
        checkPage(query, page.items().size(), page.next(), page.completeAt());
        var seen = new HashSet<Address>();
        for (var item : page.items()) {
            if (query instanceof Find find
                    && (!find.kind().equals(item.kind()) || item.partType().isPresent())) return gap(Gap.UNAVAILABLE);
            if (query instanceof Search search) {
                var root = search.root();
                var kind = kinds.get(root.kind());
                var type = item.partType().orElse(null);
                if (kind == null
                        || type == null
                        || item.partKey().isEmpty()
                        || item.version().isEmpty()
                        || !root.item().equals(item.item())
                        || !root.kind().equals(item.kind())
                        || root.partType().filter(asked -> !asked.equals(type)).isPresent()
                        || root.partKey()
                                .filter(asked -> !item.partKey().equals(Optional.of(asked)))
                                .isPresent()
                        || (root.version().isPresent()
                                && !kind.ownVersion(type)
                                && !root.itemVersion().equals(item.itemVersion()))
                        || (search.text().isEmpty() && !seen.add(item))) return gap(Gap.UNAVAILABLE);
            }
            if (visibility(item).isEmpty()) return gap(Gap.REFUSED);
        }
        return page.without(refusing(page.authors()));
    }

    public static <A extends AccessParameters> ItemParts.Matches find(
            Integration<?, ?, ?, A> integration,
            List<ItemReads.Grants> grants,
            String purpose,
            PersonAiChoices choices,
            Find find) {
        var source = integration.read().parts();
        if (!source.kinds().containsKey(find.kind())) return ItemParts.Matches.gap(Gap.UNSUPPORTED);
        if (grants.isEmpty()) return ItemParts.Matches.gap(Gap.UNAVAILABLE);
        var readers = grants.stream()
                .map(grant -> new PartReads<>(integration, grant, purpose, choices))
                .toList();
        var first = readers.getFirst();
        var byConnection = new HashMap<Long, PartReads<A>>();
        for (var reader : readers) {
            if (reader.workspaceId() != first.workspaceId()
                    || reader.accountId() != first.accountId()
                    || byConnection.put(reader.connectionId(), reader) != null) throw new SecurityException();
        }
        var result = ItemReads.together(
                readers.stream().map(reader -> reader.reads).toList(),
                new Request(purpose, Set.of()),
                imports -> source.find(imports, find));
        checkPage(find, result.items().size(), result.next(), result.completeAt());
        for (var item : result.items()) {
            var selected = byConnection.get(item.connectionId());
            if (selected == null
                    || !find.kind().equals(item.address().kind())
                    || selected.visibility(item.address()).isEmpty()) throw new SecurityException();
        }
        return result;
    }

    private static void checkPage(Query query, int size, Optional<ItemParts.Page> next, Optional<String> completeAt) {
        var page = query.page();
        if (size > page.limit()
                || next.filter(value -> value.offset() <= page.offset()).isPresent())
            throw new IllegalStateException("Invalid candidate page");
        if (completeAt.isEmpty()) return;
        var root = switch (query) {
            case Find ignored -> Optional.<String>empty();
            case Search search -> search.root().version();
        };
        if ((page.offset() != 0 && root.isEmpty()) || (root.isPresent() && !root.equals(completeAt)))
            throw new IllegalStateException("Unproved coverage");
    }

    private static Candidates gap(Gap gap) {
        return Candidates.gap(gap);
    }

    /** Whether the address is one of the tool at this origin. */
    public static boolean sameOrigin(URI origin, URI url) {
        return url.isAbsolute()
                && url.getHost() != null
                && url.getRawUserInfo() == null
                && url.getScheme().equalsIgnoreCase(origin.getScheme())
                && url.getHost().equalsIgnoreCase(origin.getHost())
                && url.getPort() == origin.getPort()
                && url.normalize().equals(url);
    }

    /** One authorized reader and origin per connection. Never follow a redirect or fetch a supplied URL. */
    private record ItemLinks<A extends AccessParameters>(
            URI origin, ItemContent.Links<A> links, ItemReads<ItemContent, ItemContent, A> reads, PartReads<A> reader) {
        private boolean matches(URI url) {
            return sameOrigin(origin, url);
        }

        Optional<ItemContent.Destination> destination(URI url) {
            if (!url.isAbsolute() || !matches(url)) return Optional.empty();
            return links.destination(origin, url)
                    .map(to -> new ItemContent.Destination(
                            new CanonicalDigest()
                                    .add(reader.provider())
                                    .add(origin.toString())
                                    .add(to.key())
                                    .hex(),
                            to.part(),
                            to.version()));
        }

        Optional<Address> match(URI url) {
            if (!url.isAbsolute() || !matches(url)) return Optional.empty();
            var request = new Request(reader.purpose(), Set.of());
            return reads.read(request, access -> links.parse(access, origin, url))
                    .filter(reader::covers);
        }

        /** The address in the version that is there now. Empty when that version does not have the location. */
        Optional<Address> resolve(URI url) {
            return match(url).flatMap(address -> {
                Answer answer;
                try {
                    answer = reader.open(address);
                } catch (ItemParts.AwayException away) {
                    return Optional.empty();
                }
                if (!(answer instanceof Content opened)) return Optional.empty();
                var exact = address.at(exactVersion(address, opened.value()));
                return reader.covers(exact) ? Optional.of(exact) : Optional.empty();
            });
        }

        /** One part is cited with its own version, which can name more than the version of the item. */
        private static String exactVersion(Address address, ItemContent content) {
            return address.partKey().isPresent() && content.parts().size() == 1
                    ? content.parts().getFirst().version()
                    : content.version();
        }

        Optional<URI> link(Address address) {
            if (!reader.covers(address)) return Optional.empty();
            var uri = reads.read(reader.request(address), access -> links.link(access, origin, address));
            return resolve(uri)
                    .filter(found -> address.at(found.version().orElseThrow()).equals(found)
                            && address.itemVersion()
                                    .filter(version -> !found.itemVersion().equals(Optional.of(version)))
                                    .isEmpty())
                    .map(ignored -> uri);
        }
    }
}
