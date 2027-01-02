package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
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

    /** Only the provider selects the ordinary part used to verify a shared destination. */
    public Address destination(String kind, String item) {
        if (accountId() != 0 || !purpose.equals("SHARED") || shared.isPresent()) throw new SecurityException();
        var part = source.sharedPart(kind).orElseThrow(SecurityException::new);
        var root = new Address(kind, item, part, Optional.empty(), Optional.empty());
        if (!declared(root)) throw new SecurityException();
        var current = reads.get(request(root), item)
                .filter(value -> value.item().equals(item))
                .orElseThrow(SecurityException::new);
        return checked(root.at(current.version()));
    }

    public Address reviewDestination(String kind, String item, String revision) {
        if (accountId() != 0 || !purpose.equals("REVIEW") || shared.isPresent()) throw new SecurityException();
        var part = source.sharedPart(kind).orElseThrow(SecurityException::new);
        return checked(new Address(kind, item, part, Optional.empty(), Optional.of(revision)));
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
    public boolean visibleToItemReaders(Address destination, Address target, String projection) {
        if (accountId() != 0
                || !Set.of("SHARED", "REVIEW").contains(purpose)
                || !declared(destination)
                || !declared(target)) return false;
        boolean sameItem =
                destination.kind().equals(target.kind()) && destination.item().equals(target.item());
        var kind = kinds.get(target.kind());
        if (kind == null
                || destination.version().isEmpty()
                || (sameItem
                        && !destination.version().equals(target.version())
                        && !kind.independentVersions().contains(target.part()))) return false;
        var fields = Set.copyOf(List.of(destination.part(), target.part()));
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
    public Optional<ItemContent.Target> match(URI uri) {
        return links.match(uri);
    }

    @Override
    public Optional<ItemContent.Target> resolve(URI uri) {
        return links.resolve(uri);
    }

    @Override
    public Optional<URI> link(ItemContent.Target target) {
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
        var parts = new HashMap<String, String>();
        kind.parts().forEach((part, description) -> {
            boolean independent = kind.independentVersions().contains(part)
                    || kind.independentVersions().contains(address.part());
            var root = part.equals(address.part())
                    ? address
                    : new Address(
                            address.kind(),
                            address.item(),
                            part,
                            Optional.empty(),
                            independent ? Optional.empty() : address.version());
            if (visibility(root).isPresent()) parts.put(part, description);
        });
        if (parts.isEmpty() || !before.equals(visibility(address))) return Optional.empty();
        var independent = new HashSet<>(kind.independentVersions());
        independent.retainAll(parts.keySet());
        var authored = new HashSet<>(kind.authoredParts());
        authored.retainAll(parts.keySet());
        return Optional.of(new Kind(
                kind.common(),
                kind.instructions(),
                kind.filterHelp(),
                parts,
                kind.relations(),
                independent,
                authored,
                kind.localRelations(),
                kind.notSearched()));
    }

    private boolean session() {
        return purpose.equals(accountId() == 0 ? "SHARED" : "PERSONAL");
    }

    private boolean declared(Address address) {
        var kind = kinds.get(address.kind());
        return kind != null && kind.parts().containsKey(address.part());
    }

    private Request request(Address address) {
        return new Request(purpose, Set.of(address.part()));
    }

    @Override
    public Optional<String> visibility(Address address) {
        if (!declared(address)) return Optional.empty();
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
    public Optional<ItemContent> metadata(Address address) {
        if (!purpose.equals("VIEW")
                || accountId() <= 0
                || shared.isPresent()
                || !address.part().equals("metadata")
                || address.version().isPresent()
                || address.member().isPresent()
                || !declared(address)) return Optional.empty();
        var before = visibility(address);
        if (before.isEmpty()) return Optional.empty();
        return reads.get(request(address), address.item())
                .filter(value -> address.item().equals(value.item()))
                .filter(value -> before.equals(visibility(address.at(value.version()))));
    }

    @Override
    public Answer open(Address address) {
        var kind = kinds.get(address.kind());
        if (kind == null || !kind.parts().containsKey(address.part())) return Gap.UNSUPPORTED;
        var before = visibility(address);
        if (before.isEmpty()) return Gap.REFUSED;
        Answer answer;
        try {
            answer = reads.read(request(address), access -> source.open(access, address));
        } catch (ItemParts.AwayException away) {
            if (!session()) return Gap.UNAVAILABLE;
            throw away;
        }
        if (answer instanceof Content content) {
            var value = content.value();
            if (!address.item().equals(value.item())
                    || address.version().filter(v -> !v.equals(value.version())).isPresent()) return Gap.UNAVAILABLE;
            if (!before.equals(visibility(address.at(value.version())))) return Gap.REFUSED;
            return permitted(content.checked(kind, address));
        }
        return answer;
    }

    /** Only a page of Hephaestus shows the words of a person who chose No AI. Every other purpose can feed a model. */
    private Set<PersonIdentity> refusing(Collection<PersonIdentity> authors) {
        return purpose.equals("VIEW") || authors.isEmpty() ? Set.of() : choices.refusing(authors);
    }

    @Override
    public Optional<String> discussionPart(String kind) {
        return source.discussionPart(kind);
    }

    /** Only a session asks for this: one that writes for every reader of the item, or that of one person. */
    @Override
    public Optional<ItemParts.Messages> discussion(Address of) {
        if (!session() || !covers(of)) return Optional.empty();
        var address = source.discussionPart(of.kind())
                .map(part -> new Address(of.kind(), of.item(), part, Optional.empty(), Optional.empty()))
                .filter(part -> visibility(part).isPresent());
        var found = address.flatMap(part -> reads.read(request(part), access -> source.discussion(access, part)));
        // Access can end while the tool answers.
        return found.filter(_ -> covers(of) && address.flatMap(this::visibility).isPresent())
                .map(this::permitted);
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
        var authors = new HashSet<PersonIdentity>();
        stored.authors().values().forEach(authors::addAll);
        return stored.without(refusing(authors));
    }

    @Override
    public ItemParts.ImageRead image(Address address, Content opened) {
        if (!declared(address)
                || address.version().isEmpty()
                || address.member().isEmpty()) return Gap.UNSUPPORTED;
        if (!address.item().equals(opened.value().item())
                || !address.version().equals(Optional.of(opened.value().version()))) return Gap.UNAVAILABLE;
        var before = visibility(address);
        if (before.isEmpty() || permitted(opened) instanceof Gap) return Gap.REFUSED;
        var answer = reads.read(request(address), access -> source.image(access, address));
        return before.equals(visibility(address)) ? answer : Gap.REFUSED;
    }

    @Override
    public Candidates find(Find find) {
        if (!kinds.containsKey(find.kind())) return gap(Gap.UNSUPPORTED);
        return candidates(find, new Request(purpose, Set.of()));
    }

    @Override
    public Candidates search(Search search) {
        return from(search.root(), search);
    }

    @Override
    public Candidates follow(Follow follow) {
        var kind = kinds.get(follow.root().kind());
        if (kind == null || !kind.localRelations().contains(follow.relation())) return gap(Gap.UNSUPPORTED);
        return from(follow.root(), follow);
    }

    private Candidates from(Address root, Query query) {
        if (!declared(root)) return gap(Gap.UNSUPPORTED);
        var before = visibility(root);
        if (before.isEmpty()) return gap(Gap.REFUSED);
        var page = candidates(query, request(root));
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
        for (var item : page.items()) {
            if (query instanceof Follow follow
                    && (!follow.root().item().equals(item.item())
                            || !follow.root().kind().equals(item.kind()))) return gap(Gap.UNAVAILABLE);
            if (query instanceof Find find && !find.kind().equals(item.kind())) return gap(Gap.UNAVAILABLE);
            if (query instanceof Search search
                    && (!search.root().item().equals(item.item())
                            || !search.root().kind().equals(item.kind())
                            || !search.root().part().equals(item.part())
                            // A member has a version of its own. The source compared the version of the whole part.
                            || (search.root().version().isPresent()
                                    && search.root().member().equals(item.member())
                                    && !search.root().version().equals(item.version())))) return gap(Gap.UNAVAILABLE);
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
        if (!source.kinds().containsKey(find.kind()))
            return new ItemParts.Matches(List.of(), Optional.of(Gap.UNSUPPORTED), Optional.empty(), Optional.empty());
        if (grants.isEmpty())
            return new ItemParts.Matches(List.of(), Optional.of(Gap.UNAVAILABLE), Optional.empty(), Optional.empty());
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
            case Follow follow -> follow.root().version();
            case Search search -> search.root().version();
        };
        if ((page.offset() != 0 && root.isEmpty()) || (root.isPresent() && !root.equals(completeAt)))
            throw new IllegalStateException("Unproved coverage");
    }

    private static Candidates gap(Gap gap) {
        return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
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
                            to.member(),
                            to.place(),
                            to.version()));
        }

        Optional<Target> match(URI url) {
            if (!url.isAbsolute() || !matches(url)) return Optional.empty();
            var request = new Request(reader.purpose(), Set.of());
            return reads.read(request, access -> links.parse(access, origin, url))
                    .filter(target -> reader.covers(target.address()));
        }

        Optional<Target> resolve(URI url) {
            return match(url).flatMap(target -> {
                var address = target.address();
                Answer answer;
                try {
                    answer = reader.open(address);
                } catch (ItemParts.AwayException away) {
                    return Optional.empty();
                }
                if (!(answer instanceof Content opened)) return Optional.empty();
                var content = opened.value();
                var place = target.place()
                        .flatMap(id -> links.locate(id, content))
                        .filter(id -> content.parts().stream()
                                .anyMatch(part -> part.place().equals(id)));
                if (target.place().isPresent() && place.isEmpty()) return Optional.empty();
                var exact = address.at(content.version());
                if (!reader.covers(exact)) return Optional.empty();
                return Optional.of(new Target(exact, place));
            });
        }

        Optional<URI> link(Target target) {
            var address = target.address();
            if (!reader.covers(address)) return Optional.empty();
            var request = new Request(reader.purpose(), Set.of(address.part()));
            var uri = reads.read(request, access -> links.link(access, origin, target));
            return resolve(uri)
                    .filter(found -> address.at(found.address().version().orElseThrow())
                                    .equals(found.address())
                            && (address.version().isEmpty()
                                    || address.version().equals(found.address().version()))
                            && target.place().equals(found.place()))
                    .map(ignored -> uri);
        }
    }
}
