package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Native queries apply the access condition before paging. Discovery returns addresses, never snippets. */
@NamedInterface(name = "spi", propagate = false)
public interface ItemParts<A extends AccessParameters> {
    /** Fixed destination of a shared answer. Connections rechecks the audience on every read. */
    @NamedInterface(name = "integrations", propagate = false)
    @FunctionalInterface
    interface Shared {
        boolean covers(long connection, Address address, String projection, boolean workspace, boolean members);
    }

    /** Bound by Connections. No request can choose a reader, provider or workspace. */
    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Authorized permits PartReads {
        long workspaceId();

        long connectionId();

        long accountId();

        String provider();

        String purpose();

        Optional<Shared> shared();

        Optional<ItemContent.Destination> destination(URI link);

        List<URI> references(URI source, String text);

        /** Match a link without fetching its destination. */
        Optional<ItemContent.Target> match(URI link);

        Optional<ItemContent.Target> resolve(URI link);

        Optional<URI> link(ItemContent.Target target);

        boolean covers(Address address);

        Optional<Kind> describe(Address address);

        Map<String, Kind> kinds();

        Candidates find(Find find);

        Candidates search(Search search);

        Candidates follow(Follow follow);

        Optional<String> visibility(Address address);

        /** The local metadata of a current item, for a member looking at a list of work. */
        Optional<ItemContent> metadata(Address address);

        /**
         * What the part shows now.
         *
         * @throws AwayException to a session, for the part with what people wrote, while the tool gives no answer. Everybody
         *     else gets {@link Gap#UNAVAILABLE}
         */
        Answer open(Address address);

        /** The part that holds what people wrote about an item of this kind. */
        Optional<String> discussionPart(String kind);

        /**
         * What people wrote where this item is discussed, without the words of a person who chose No AI. Empty when
         * nobody can read it now.
         *
         * @throws AwayException while the tool gives no answer
         */
        Optional<Messages> discussion(Address address);

        /** Asks the authors of stored content again. Only the pages of Hephaestus show what this leaves out. */
        Answer permitted(Content stored);

        /** The image of a part that this reader opened, so nobody gets an image whose author they did not ask. */
        ImageRead image(Address address, Content opened);
    }

    /** A tool gives no answer now. This says nothing about the work. */
    @NamedInterface(name = "integrations", propagate = false)
    final class AwayException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final @Nullable Instant until;

        /** @param until when the tool takes requests again, if it says so */
        public AwayException(@Nullable Instant until, Throwable cause) {
            super("The tool gives no answer now", cause);
            this.until = until;
        }

        public @Nullable Instant until() {
            return until;
        }
    }

    /**
     * One message in a place where people talk.
     *
     * @param item the item that the message belongs to. A channel holds more than one
     * @param thread the thread, as an event of this tool names it
     * @param top whether everybody in the place sees it without opening a thread
     * @param resolved whether people closed its thread. It is then no part of the talk, and it still exists
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Posted(
            String item,
            String thread,
            String id,
            boolean top,
            PersonIdentity writer,
            @Nullable String name,
            Instant at,
            String text,
            boolean resolved) {
        /** At most the first {@code size} characters, never half of one. */
        public String start(int size) {
            return text.length() <= size
                    ? text
                    : text.substring(0, text.offsetByCodePoints(0, text.codePointCount(0, size) - 1)) + "…";
        }

        @Override
        public String toString() {
            return "Posted[redacted]";
        }
    }

    /** @param complete the items whose messages are all here. Only there a missing message is a deleted one */
    @NamedInterface(name = "integrations", propagate = false)
    record Messages(List<Posted> messages, Set<String> complete) {
        public Messages {
            messages = List.copyOf(messages);
            complete = Set.copyOf(complete);
        }
    }

    /**
     * A message that a session was told. It holds no words.
     *
     * @param words the digest of what was shown
     * @param size how many characters were shown at most; null for the whole message
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Told(
            String item, String id, String words, @Nullable Integer size) {
        public static Told of(Posted message, @Nullable Integer size) {
            return new Told(message.item(), message.id(), words(message, size), size);
        }

        /** Whether the message still begins with what was shown. */
        public boolean stands(Posted now) {
            return words.equals(words(now, size));
        }

        private static String words(Posted message, @Nullable Integer size) {
            return CanonicalDigest.sha256Hex(size == null ? message.text() : message.start(size));
        }
    }

    /** Independent parts, such as comments on a commit, fix their own version when first opened. */
    @NamedInterface(name = "integrations", propagate = false)
    record Kind(
            String common,
            String instructions,
            String filterHelp,
            Map<String, String> parts,
            Map<String, String> relations,
            Set<String> independentVersions,
            Set<String> authoredParts,
            Set<String> localRelations,
            List<String> notSearched) {
        public Kind(
                String common,
                String instructions,
                String filterHelp,
                Map<String, String> parts,
                Map<String, String> relations,
                Set<String> independentVersions,
                Set<String> authoredParts) {
            this(
                    common,
                    instructions,
                    filterHelp,
                    parts,
                    relations,
                    independentVersions,
                    authoredParts,
                    Set.of(),
                    List.of());
        }

        public Kind(
                String common,
                String instructions,
                String filterHelp,
                Map<String, String> parts,
                Map<String, String> relations,
                Set<String> independentVersions) {
            this(common, instructions, filterHelp, parts, relations, independentVersions, Set.of());
        }

        public Kind(
                String common,
                String instructions,
                String filterHelp,
                Map<String, String> parts,
                Map<String, String> relations) {
            this(common, instructions, filterHelp, parts, relations, Set.of());
        }

        public Kind {
            independentVersions = Set.copyOf(independentVersions);
            authoredParts = Set.copyOf(authoredParts);
            if (!parts.keySet().containsAll(independentVersions)
                    || !parts.keySet().containsAll(authoredParts))
                throw new IllegalArgumentException("Undeclared part");
            parts = Map.copyOf(parts);
            relations = Map.copyOf(relations);
            localRelations = Set.copyOf(localRelations);
            notSearched = List.copyOf(notSearched);
            if (!relations.keySet().containsAll(localRelations)
                    || localRelations.contains("mentions")
                    || localRelations.contains("links")) throw new IllegalArgumentException("Invalid local relation");
            if (common.isBlank()
                    || instructions.isBlank()
                    || filterHelp.isBlank()
                    || parts.isEmpty()
                    || !valid(parts)
                    || !valid(relations)) throw new IllegalArgumentException("Invalid item declaration");
        }

        private static boolean valid(Map<String, String> entries) {
            return entries.entrySet().stream()
                    .allMatch(entry -> !entry.getKey().isBlank()
                            && !entry.getValue().isBlank()
                            && entry.getValue().length() <= 1024);
        }
    }

    /** The item is the decimal Work ID. The member identifies one independently readable file or comment. */
    @NamedInterface(name = "integrations", propagate = false)
    record Address(String kind, String item, String part, Optional<String> member, Optional<String> version) {
        public Address {
            if (kind.isBlank()
                    || !item.matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(item) <= 0
                    || part.isBlank()
                    || member.filter(String::isBlank).isPresent()
                    || version.filter(String::isBlank).isPresent()) throw new IllegalArgumentException();
        }

        public Address at(String revision) {
            return new Address(kind, item, part, member, Optional.of(revision));
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Page(int offset, int limit) {
        public static Optional<Page> from(String cursor) {
            if (!cursor.matches("0|[1-9][0-9]{0,8}")) return Optional.empty();
            return Optional.of(new Page(Integer.parseInt(cursor), 25));
        }

        public String nextCursor() {
            return Integer.toString(offset + limit);
        }

        public Page {
            if (offset < 0 || limit < 1 || limit > 100 || offset > Integer.MAX_VALUE - limit)
                throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Query permits Find, Search, Follow {
        Page page();
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Find(String kind, String filter, Page page) implements Query {
        public Find {
            if (kind.isBlank() || filter.length() > 1024) throw new IllegalArgumentException();
        }
    }

    /** Empty text enumerates the members of a fixed revision for capture or review. */
    @NamedInterface(name = "integrations", propagate = false)
    record Search(Address root, String text, Page page) implements Query {
        public Search {
            if (text.length() > 1024
                    || (text.isBlank() && (!text.isEmpty() || root.version().isEmpty())))
                throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Follow(Address root, String relation, boolean incoming, Page page) implements Query {}

    @NamedInterface(name = "integrations", propagate = false)
    enum Gap implements Answer, ImageRead {
        UNAVAILABLE,
        UNRESOLVED,
        REFUSED,
        TOO_LARGE,
        UNSUPPORTED,
        INCOMPLETE
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Candidates(
            List<Address> items,
            Optional<Gap> gap,
            Optional<Page> next,
            Optional<String> completeAt,
            Map<Address, List<String>> sourcePlaces,
            Map<Address, List<Set<PersonIdentity>>> passages) {
        public Candidates(List<Address> items, Optional<Gap> gap, Optional<Page> next, Optional<String> completeAt) {
            this(items, gap, next, completeAt, Map.of());
        }

        public Candidates(
                List<Address> items,
                Optional<Gap> gap,
                Optional<Page> next,
                Optional<String> completeAt,
                Map<Address, List<String>> sourcePlaces) {
            this(items, gap, next, completeAt, sourcePlaces, Map.of());
        }

        /** Names the authors of each passage that matched. A search in written words must name them. */
        public Candidates matching(Map<Address, List<Set<PersonIdentity>>> passages) {
            var kept = new HashMap<>(passages);
            kept.keySet().retainAll(items);
            return new Candidates(items, gap, next, completeAt, sourcePlaces, kept);
        }

        Set<PersonIdentity> authors() {
            return passages.values().stream()
                    .flatMap(List::stream)
                    .flatMap(Set::stream)
                    .collect(Collectors.toSet());
        }

        /** A result stays if one of its passages is by nobody in {@code refused}. */
        Candidates without(Set<PersonIdentity> refused) {
            var kept = items.stream()
                    .filter(item -> !passages.containsKey(item)
                            || Objects.requireNonNull(passages.get(item)).stream()
                                    .anyMatch(authors -> Collections.disjoint(authors, refused)))
                    .toList();
            if (kept.size() == items.size()) return this;
            var places = new HashMap<>(sourcePlaces);
            places.keySet().retainAll(kept);
            return new Candidates(
                    kept, Optional.of(gap.orElse(Gap.INCOMPLETE)), next, Optional.empty(), places, Map.of());
        }

        public Candidates {
            items = List.copyOf(items);
            var places = new HashMap<Address, List<String>>();
            for (var entry : sourcePlaces.entrySet()) {
                if (!items.contains(entry.getKey())
                        || entry.getValue().isEmpty()
                        || entry.getValue().stream().anyMatch(String::isBlank))
                    throw new IllegalArgumentException("Invalid source place");
                places.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
            sourcePlaces = Map.copyOf(places);
            passages = Map.copyOf(passages);
            coverage(gap, next, completeAt);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Answer permits Content, Gap {}

    /**
     * Use a content digest for mutable data with no native version.
     *
     * @param writers all people of the visible projection, also those who only took part, such as a co-author
     * @param authors by place, those whom the provider names as the authors of that part. A byline names one too. If one
     *     of them chose No AI, no model gets the part.
     * @param withheld whether parts are left out because their author chose No AI
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Content(
            ItemContent value,
            Set<PersonIdentity> writers,
            Map<String, Set<PersonIdentity>> authors,
            boolean withheld,
            Optional<Gap> gap)
            implements Answer {
        public Content {
            var named = new HashMap<String, Set<PersonIdentity>>();
            var all = new HashSet<>(writers);
            for (var part : value.parts()) {
                var by = new HashSet<>(authors.getOrDefault(part.place(), Set.of()));
                var byline = part.byline();
                if (byline != null) by.add(byline.writer());
                if (!by.isEmpty()) named.put(part.place(), Set.copyOf(by));
                all.addAll(by);
            }
            if (!named.keySet().containsAll(authors.keySet())) throw new IllegalArgumentException("Unknown place");
            authors = Map.copyOf(named);
            writers = Set.copyOf(all);
        }

        /** The provider names no author except in the bylines. */
        public Content(ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap) {
            this(value, writers, Map.of(), false, gap);
        }

        /** The provider names the same authors for every part, as it does for a version of a file. */
        public static Content by(Set<PersonIdentity> authors, ItemContent value, Optional<Gap> gap) {
            return by(authors, value, authors, gap);
        }

        public static Content by(
                Set<PersonIdentity> authors, ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap) {
            var named = new HashMap<String, Set<PersonIdentity>>();
            if (!authors.isEmpty()) value.parts().forEach(part -> named.put(part.place(), authors));
            return new Content(value, writers, named, false, gap);
        }

        public Set<PersonIdentity> authorsOf(String place) {
            return authors.getOrDefault(place, Set.of());
        }

        Answer without(Set<PersonIdentity> refused) {
            var kept = value.parts().stream()
                    .filter(part -> Collections.disjoint(authorsOf(part.place()), refused))
                    .toList();
            if (kept.size() == value.parts().size()) return this;
            if (kept.isEmpty()) return Gap.REFUSED;
            var named = new HashMap<String, Set<PersonIdentity>>();
            for (var part : kept) {
                var by = authorsOf(part.place());
                if (!by.isEmpty()) named.put(part.place(), by);
            }
            var others = new HashSet<>(writers);
            others.removeAll(refused);
            return new Content(
                    new ItemContent(value.item(), value.version(), kept),
                    others,
                    named,
                    true,
                    Optional.of(gap.orElse(Gap.INCOMPLETE)));
        }

        Content checked(Kind kind, Address address) {
            if (gap.isEmpty()
                    && kind.authoredParts().contains(address.part())
                    && value.parts().stream().anyMatch(part -> part.byline() == null))
                return new Content(value, writers, authors, withheld, Optional.of(Gap.INCOMPLETE));
            return this;
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Located(long connectionId, Address address, Optional<String> place, List<String> sourcePlaces) {
        public Located(long connectionId, Address address, Optional<String> place) {
            this(connectionId, address, place, List.of());
        }

        public Located {
            sourcePlaces = List.copyOf(sourcePlaces);
            if (sourcePlaces.stream().anyMatch(String::isBlank))
                throw new IllegalArgumentException("Empty source place");
            if (connectionId <= 0 || place.filter(String::isBlank).isPresent()) throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Matches(List<Located> items, Optional<Gap> gap, Optional<Page> next, Optional<String> completeAt) {
        public static Matches local(Authorized reader, Candidates candidates) {
            return new Matches(
                    candidates.items().stream()
                            .map(item -> new Located(
                                    reader.connectionId(),
                                    item,
                                    Optional.empty(),
                                    candidates.sourcePlaces().getOrDefault(item, List.of())))
                            .toList(),
                    candidates.gap(),
                    candidates.next(),
                    candidates.completeAt());
        }

        public Matches {
            items = List.copyOf(items);
            coverage(gap, next, completeAt);
        }
    }

    /** Only an exhaustive list at a known revision can establish absence. */
    private static void coverage(Optional<Gap> gap, Optional<Page> next, Optional<String> completeAt) {
        if (completeAt.filter(String::isBlank).isPresent()
                || completeAt.isPresent() == gap.isPresent()
                || (next.isPresent() && !gap.equals(Optional.of(Gap.INCOMPLETE))))
            throw new IllegalArgumentException("A result needs a fixed revision or a gap");
    }

    /** Choose one permitted import per item before filtering, sorting and paging. */
    default Matches find(List<ItemAccess<A>> imports, Find find) {
        if (imports.size() != 1)
            return new Matches(List.of(), Optional.of(Gap.UNSUPPORTED), Optional.empty(), Optional.empty());
        var access = imports.getFirst();
        var result = query(access, find);
        return new Matches(
                result.items().stream()
                        .map(item -> new Located(
                                access.parameters().connectionId(),
                                item,
                                Optional.empty(),
                                result.sourcePlaces().getOrDefault(item, List.of())))
                        .toList(),
                result.gap(),
                result.next(),
                result.completeAt());
    }

    Map<String, Kind> kinds();

    Candidates query(ItemAccess<A> access, Query query);

    /** Stable identifier of the exact permitted projection. Empty means this reader cannot open the part. */
    Optional<String> visibility(ItemAccess<A> access, Address address);

    /** Ordinary destination for shared sessions. It must use the current item version returned by Read.get. */
    default Optional<String> sharedPart(String kind) {
        return Optional.empty();
    }

    /** The part that holds what people wrote about an item of this kind. */
    default Optional<String> discussionPart(String kind) {
        return Optional.empty();
    }

    /** Leave out what only some readers of the item can open, such as an internal note. See {@link AwayException}. */
    default Optional<Messages> discussion(ItemAccess<A> access, Address address) {
        return Optional.empty();
    }

    /** True for a part or member with a narrower audience than the item, such as an internal note.
     * A collection containing such members must exclude them or mark the collection restricted too. */
    default boolean restricted(ItemAccess<A> access, Address address) {
        return false;
    }

    /** The provider can prove that every reader of the destination may open this other item on the connection. */
    default boolean visibleToReadersOf(ItemAccess<A> access, Address destination, Address target) {
        return false;
    }

    /** Workspace members may open this part without a separate provider grant. */
    default boolean workspaceVisible(ItemAccess<A> access, Address address) {
        return false;
    }

    /** All readers of the destination as linked account IDs. Empty means the full audience is unknown. */
    default Optional<Set<Long>> audience(ItemAccess<A> access, Address destination) {
        return Optional.empty();
    }

    /** Only opt in when the same projection can be checked for each member independently. */
    default boolean shareWithMembers() {
        return false;
    }

    Answer open(ItemAccess<A> access, Address address);

    int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface ImageRead permits Image, Gap {}

    @NamedInterface(name = "integrations", propagate = false)
    final class Image implements ImageRead {
        private final byte[] bytes;

        public Image(byte[] bytes) {
            this.bytes = bytes.clone();
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /** Fetch a single image at the opened version. Check hosts on redirects and bound the stream before buffering. */
    default ImageRead image(ItemAccess<A> access, Address address) {
        return Gap.UNSUPPORTED;
    }
}
