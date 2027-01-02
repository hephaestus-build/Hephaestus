package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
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
        Optional<Address> match(URI link);

        Optional<Address> resolve(URI link);

        Optional<URI> link(Address target);

        boolean covers(Address address);

        Optional<Kind> describe(Address address);

        Map<String, Kind> kinds();

        Candidates find(Find find);

        Candidates search(Search search);

        Optional<String> visibility(Address address);

        /** Whether the source reads again who can open this item, so a refusal now can end with that read. */
        boolean confirmsReaders(Address address);

        /** The fields of a current item, for a member looking at a list of work. */
        Optional<ItemContent> current(Address item);

        /**
         * An answer is as exact as its address: the fields, people and counts of an item, the parts of one type in
         * order, one part, one field of the item or of a part, or the passage at a location with what surrounds it.
         *
         * @throws AwayException to a session, for the comments of an item, while the tool gives no answer. Everybody
         *     else gets {@link Gap#UNAVAILABLE}
         */
        Answer open(Address address);

        /** The item with its saved versions from the newest. The answer for an item alone does not list them. */
        Answer versions(Address item);

        /**
         * What people wrote on this item, without the words of a person who chose No AI. Empty when nobody can read
         * it now.
         *
         * @throws AwayException while the tool gives no answer
         */
        Optional<Messages> messages(Address item);

        /** Those of these people whose choice of No AI keeps them out of an answer to this reader. */
        Set<PersonIdentity> refusing(Collection<PersonIdentity> people);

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
     * One comment of an item, as a message of its thread.
     *
     * @param item the item that the message belongs to. A channel holds more than one
     * @param thread the thread, as an event of this tool names it
     * @param top whether everybody who opens the item sees it without opening a thread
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

    /**
     * The one declaration of a kind of item: what it is called, what it is made of, what can happen to it and how a
     * model reads it. The manifest of the tool holds it, so it is there while the tool is switched off.
     *
     * @param common the name that groups the same work of more than one tool. A practice selects by it
     * @param parts the one place that says which part types a kind has. A kind without part types is only its fields,
     *     such as a repository
     * @param relations the name of each relation with its help text
     * @param events what can happen to such an item and stays in its history. A Workflow can start by it
     * @param heard what else the tool reports of such an item. A conversation gets it, and no history keeps it
     * @param roles the roles of the people that {@code open} names, from {@link ItemContent.Person}
     * @param states in the tool's order; an item is in the first one that applies, or in none. Empty if the tool or
     *     Hephaestus keeps no fact that says who has the next step
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Kind(
            String common,
            Words name,
            Help help,
            Map<PartType, Declared> parts,
            Map<String, String> relations,
            Map<EventType, EventUse> events,
            Set<EventType> heard,
            Set<String> roles,
            List<StateUse> states) {
        /** A kind whose every event stays in its history. */
        public Kind(
                String common,
                Words name,
                Help help,
                Map<PartType, Declared> parts,
                Map<String, String> relations,
                Map<EventType, EventUse> events,
                Set<String> roles,
                List<StateUse> states) {
            this(common, name, help, parts, relations, events, Set.of(), roles, states);
        }

        /** A kind that no event, person or state is known of. */
        public Kind(
                String common, Words name, Help help, Map<PartType, Declared> parts, Map<String, String> relations) {
            this(common, name, help, parts, relations, Map.of(), Set.of(), List.of());
        }

        public Kind {
            parts = Map.copyOf(parts);
            relations = Map.copyOf(relations);
            events = Map.copyOf(events);
            heard = Set.copyOf(heard);
            roles = Set.copyOf(roles);
            states = List.copyOf(states);
            if (common.isBlank()
                    || !ItemContent.Person.ROLES.containsAll(roles)
                    || !Collections.disjoint(events.keySet(), heard)
                    || states.stream().map(StateUse::state).distinct().count() != states.size()
                    || !relations.entrySet().stream()
                            .allMatch(entry -> !entry.getKey().isBlank() && Help.fits(entry.getValue())))
                throw new IllegalArgumentException("Invalid item declaration");
        }

        /** The same kind with the parts that one reader can open. */
        public Kind withParts(Map<PartType, Declared> readable) {
            return new Kind(common, name, help, readable, relations, events, heard, roles, states);
        }

        /** True for an event that a delivery of the tool can report of such an item. */
        public boolean reports(EventType type) {
            var use = events.get(type);
            return use == null ? heard.contains(type) : !use.byClock();
        }

        /** True for a part that changes on its own, such as a comment. Its address has its own version. */
        public boolean ownVersion(PartType type) {
            var declared = parts.get(type);
            return declared != null && declared.ownVersion();
        }
    }

    /**
     * What a model is told about a kind of item.
     *
     * @param filter what {@code find} looks into
     * @param notSearched what {@code find} does not look into
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Help(String instructions, String filter, List<String> notSearched) {
        public Help(String instructions, String filter) {
            this(instructions, filter, List.of());
        }

        public Help {
            notSearched = List.copyOf(notSearched);
            if (instructions.isBlank() || filter.isBlank()) throw new IllegalArgumentException("A kind needs help");
        }

        private static boolean fits(String text) {
            return !text.isBlank() && text.length() <= 1024;
        }
    }

    /**
     * One part type of a kind.
     *
     * @param locations the forms of location that a part of this type can be cited with
     * @param ownVersion the part changes on its own, so it fixes its version when it is first opened
     * @param hasWriter each part names who wrote it and when. An answer that cannot is incomplete
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Declared(String help, Set<Location.Form> locations, boolean ownVersion, boolean hasWriter) {
        public Declared {
            locations = Set.copyOf(locations);
            if (!Help.fits(help)) throw new IllegalArgumentException("Invalid part declaration");
        }

        /** A part that is fixed by the version of its item and cited by its words. */
        public static Declared text(String help) {
            return new Declared(help, Set.of(Location.Form.TEXT), false, false);
        }

        public Declared with(Location.Form... forms) {
            return new Declared(help, Set.of(forms), ownVersion, hasWriter);
        }

        public Declared own() {
            return new Declared(help, locations, true, hasWriter);
        }

        public Declared written() {
            return new Declared(help, locations, ownVersion, true);
        }
    }

    /**
     * The reference to an item, to a part of it, or to a field of one of the two. The item is the decimal Work ID.
     * Without a part type it is the item itself. A key names one part, a location a selection inside it, and a field a
     * value that the provider states about the item or the part. Only the integration reads a key.
     *
     * <p>This record is the one parser of a reference: the tools of the runtime, a link, a stored relation and stored
     * evidence all build it here, through {@link #of}.
     */
    @NamedInterface(name = "integrations", propagate = false)
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Address(
            String kind,
            String item,
            Optional<PartType> partType,
            Optional<String> partKey,
            Optional<String> field,
            Optional<Location> location,
            Optional<String> version) {
        public Address {
            if (kind.isBlank()
                    || !item.matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(item) <= 0
                    || (partKey.isPresent() && partType.isEmpty())
                    || (location.isPresent() && partKey.isEmpty())
                    || (field.isPresent() && (location.isPresent() || partType.isPresent() != partKey.isPresent()))
                    || partKey.filter(key -> !fits(key)).isPresent()
                    || field.filter(name -> name.isBlank() || name.length() > 256)
                            .isPresent()
                    || version.filter(String::isBlank).isPresent()) throw new IllegalArgumentException();
        }

        /**
         * True for a text that can be a key. The database holds a key in an index, so its size has a limit. A part
         * whose native name is longer, such as a very long path, cannot be cited: its list leaves it out and says so.
         */
        public static boolean fits(String key) {
            return !key.isBlank() && key.getBytes(StandardCharsets.UTF_8).length <= 1024;
        }

        /**
         * A reference from its words, as a tool call, a row or a link gives them. An absent member is null.
         *
         * @throws IllegalArgumentException for a reference that names no item, or a member without what it is in
         */
        public static Address of(
                String kind,
                String item,
                @Nullable String partType,
                @Nullable String partKey,
                @Nullable String field,
                @Nullable Location location,
                @Nullable String version) {
            return new Address(
                    kind,
                    item,
                    Optional.ofNullable(partType).map(PartType::of),
                    Optional.ofNullable(partKey),
                    Optional.ofNullable(field),
                    Optional.ofNullable(location),
                    Optional.ofNullable(version));
        }

        public static Address item(String kind, String item) {
            return of(kind, item, null, null, null, null, null);
        }

        /** The parts of one type, in the version of this address. */
        public Address parts(PartType type) {
            return new Address(
                    kind, item, Optional.of(type), Optional.empty(), Optional.empty(), Optional.empty(), version);
        }

        public Address part(PartType type, String key) {
            return new Address(
                    kind, item, Optional.of(type), Optional.of(key), Optional.empty(), Optional.empty(), version);
        }

        public Address part(ItemContent.PartRef part) {
            return part(part.partType(), part.partKey());
        }

        /** A field of this item or of this part. */
        public Address field(String name) {
            return new Address(kind, item, partType, partKey, Optional.of(name), Optional.empty(), version);
        }

        public Address at(String revision) {
            return new Address(kind, item, partType, partKey, field, location, Optional.of(revision));
        }

        public Address at(Location passage) {
            return new Address(kind, item, partType, partKey, Optional.empty(), Optional.of(passage), version);
        }

        /** The same item or part without a version, to read what is there now. */
        public Address now() {
            return new Address(kind, item, partType, partKey, field, location, Optional.empty());
        }

        /** The item or the whole part: what has the field or the location of this address. */
        public Address whole() {
            return location.isEmpty() && field.isEmpty()
                    ? this
                    : new Address(kind, item, partType, partKey, Optional.empty(), Optional.empty(), version);
        }

        /** The item of this address, in the same version of the item. */
        public Address root() {
            var root = item(kind, item);
            return itemVersion().map(root::at).orElse(root);
        }

        public boolean is(PartType type) {
            return partType.filter(type::equals).isPresent();
        }

        @JsonIgnore
        public Optional<ItemContent.PartRef> part() {
            return partKey.map(key -> new ItemContent.PartRef(partType.orElseThrow(), key));
        }

        /**
         * The version of the item that this address was read in. A change has two ends, so the version of a changed
         * file names the base and the head commit, and the head is the version of the item.
         */
        @JsonIgnore
        public Optional<String> itemVersion() {
            return is(PartType.CHANGED_FILE) ? version.map(Change::head) : version;
        }
    }

    /** The two ends of a change as one version: {@code <base>..<head>}. */
    @NamedInterface(name = "integrations", propagate = false)
    record Change(String base, String head) {
        public Change {
            if (base.isBlank() || head.isBlank() || base.contains("..") || head.contains(".."))
                throw new IllegalArgumentException("Invalid change");
        }

        public static Optional<Change> of(String version) {
            int cut = version.indexOf("..");
            if (cut <= 0 || cut + 2 >= version.length() || version.indexOf("..", cut + 2) >= 0) return Optional.empty();
            return Optional.of(new Change(version.substring(0, cut), version.substring(cut + 2)));
        }

        static String head(String version) {
            return of(version).map(Change::head).orElse(version);
        }

        public String version() {
            return base + ".." + head;
        }

        /** False when the address names another base. An address that names only the head accepts each base. */
        public boolean answers(Address address) {
            return address.version()
                    .filter(asked -> !asked.equals(head) && !asked.equals(version()))
                    .isEmpty();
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
    sealed interface Query permits Find, Search {
        Page page();
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Find(String kind, String filter, Page page) implements Query {
        public Find {
            if (kind.isBlank() || filter.length() > 1024) throw new IllegalArgumentException();
        }
    }

    /**
     * The root is an item, the parts of one type, or one part. Empty text lists each part of a type once, so its root
     * names the type and no key. A page after the first needs the version of the first.
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Search(Address root, String text, Page page) implements Query {
        public Search {
            if (text.length() > 1024
                    || root.location().isPresent()
                    || (text.isBlank()
                            && (!text.isEmpty()
                                    || root.partType().isEmpty()
                                    || root.partKey().isPresent()))) throw new IllegalArgumentException();
        }
    }

    /** A relation between items. Work answers it from what it has stored, not an integration. */
    @NamedInterface(name = "integrations", propagate = false)
    record Follow(Address root, String relation, boolean incoming, Page page) {}

    @NamedInterface(name = "integrations", propagate = false)
    enum Gap implements Answer, ImageRead {
        UNAVAILABLE,
        UNRESOLVED,
        REFUSED,
        TOO_LARGE,
        UNSUPPORTED,
        INCOMPLETE
    }

    /** Items for find. For search, parts with the first location that matches. Each address has its version. */
    @NamedInterface(name = "integrations", propagate = false)
    record Candidates(
            List<Address> items,
            Optional<Gap> gap,
            Optional<Page> next,
            Optional<String> completeAt,
            Map<Address, List<Set<PersonIdentity>>> passages) {
        public Candidates(List<Address> items, Optional<Gap> gap, Optional<Page> next, Optional<String> completeAt) {
            this(items, gap, next, completeAt, Map.of());
        }

        /** Names the authors of each passage that matched. A search in written words must name them. */
        public Candidates matching(Map<Address, List<Set<PersonIdentity>>> passages) {
            var kept = new HashMap<>(passages);
            kept.keySet().retainAll(items);
            return new Candidates(items, gap, next, completeAt, kept);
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
            return new Candidates(kept, Optional.of(gap.orElse(Gap.INCOMPLETE)), next, Optional.empty(), Map.of());
        }

        public Candidates {
            items = List.copyOf(items);
            passages = Map.copyOf(passages);
            coverage(gap, next, completeAt);
        }

        public static Candidates gap(Gap gap) {
            return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Answer permits Content, Gap {}

    /**
     * Use a content digest for mutable data with no native version.
     *
     * @param writers all people of the visible projection, also those who only took part, such as a co-author
     * @param fieldAuthors those whom the provider names as the authors of the fields, such as the writers of a page
     *     for its title. If one of them chose No AI, no model gets the fields.
     * @param authors by part, those whom the provider names as the authors of that part. The writer of a part is one
     *     too. If one of them chose No AI, no model gets the part.
     * @param withheld whether fields, parts or versions are left out because their author chose No AI
     * @param missing what the content can lack, in words for its reader. Only content with a gap has it
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Content(
            ItemContent value,
            Set<PersonIdentity> writers,
            Set<PersonIdentity> fieldAuthors,
            Map<ItemContent.PartRef, Set<PersonIdentity>> authors,
            boolean withheld,
            Optional<Gap> gap,
            Optional<String> missing)
            implements Answer {
        public Content {
            if (missing.isPresent() && gap.isEmpty()) throw new IllegalArgumentException("Nothing is missing");
            var named = new HashMap<ItemContent.PartRef, Set<PersonIdentity>>();
            var all = new HashSet<>(writers);
            for (var part : value.parts()) {
                var by = new HashSet<>(authors.getOrDefault(part.ref(), Set.of()));
                var written = part.by();
                if (written != null) by.add(written.writer());
                if (!by.isEmpty()) named.put(part.ref(), Set.copyOf(by));
                all.addAll(by);
            }
            if (!named.keySet().containsAll(authors.keySet())) throw new IllegalArgumentException("Unknown part");
            for (var person : value.people()) all.add(person.identity());
            all.addAll(fieldAuthors);
            fieldAuthors = Set.copyOf(fieldAuthors);
            authors = Map.copyOf(named);
            writers = Set.copyOf(all);
        }

        /** The provider names no author except the writer of each part. */
        public Content(ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap) {
            this(value, writers, gap, Optional.empty());
        }

        public Content(ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap, Optional<String> missing) {
            this(value, writers, Set.of(), Map.of(), false, gap, missing);
        }

        /** The provider names the same authors for the fields and for every part, as it does for a page. */
        public static Content by(Set<PersonIdentity> authors, ItemContent value, Optional<Gap> gap) {
            return by(authors, value, authors, gap);
        }

        public static Content by(
                Set<PersonIdentity> authors, ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap) {
            var named = new HashMap<ItemContent.PartRef, Set<PersonIdentity>>();
            if (!authors.isEmpty()) value.parts().forEach(part -> named.put(part.ref(), authors));
            return new Content(value, writers, authors, named, false, gap, Optional.empty());
        }

        public Set<PersonIdentity> authorsOf(ItemContent.PartRef part) {
            return authors.getOrDefault(part, Set.of());
        }

        /** Each person whose choice of No AI takes something out of this content. */
        Set<PersonIdentity> asked() {
            var all = new HashSet<>(fieldAuthors);
            authors.values().forEach(all::addAll);
            for (var person : value.people()) if (!person.wrote()) all.add(person.identity());
            for (var saved : value.versions().orElse(List.of())) if (saved.author() != null) all.add(saved.author());
            return all;
        }

        /**
         * Leaves out the fields and each part by one of these people, and each version that one of them saved. A person
         * who only did something to the item, such as merge it, is left out of its people, and nothing else goes. There
         * is no answer when the parts are all gone, or the fields of an answer that has no parts.
         */
        Answer without(Set<PersonIdentity> refused) {
            var kept = value.parts().stream()
                    .filter(part -> Collections.disjoint(authorsOf(part.ref()), refused))
                    .toList();
            var saved = value.versions()
                    .map(all -> all.stream()
                            .filter(version -> version.author() == null || !refused.contains(version.author()))
                            .toList());
            var people = value.people().stream()
                    .filter(person -> person.wrote() || !refused.contains(person.identity()))
                    .toList();
            boolean fields = !value.fields().isEmpty() && !Collections.disjoint(fieldAuthors, refused);
            boolean whole = kept.size() == value.parts().size() && saved.equals(value.versions()) && !fields;
            if (whole && people.size() == value.people().size()) return this;
            if (value.parts().isEmpty() ? fields : !whole && kept.isEmpty()) return Gap.REFUSED;
            var named = new HashMap<ItemContent.PartRef, Set<PersonIdentity>>();
            for (var part : kept) {
                var by = authorsOf(part.ref());
                if (!by.isEmpty()) named.put(part.ref(), by);
            }
            var others = new HashSet<>(writers);
            others.removeAll(refused);
            return new Content(
                    new ItemContent(
                            value.item(),
                            value.version(),
                            fields ? Map.of() : value.fields(),
                            people,
                            value.counts(),
                            saved,
                            kept),
                    others,
                    fields ? Set.of() : fieldAuthors,
                    named,
                    withheld || !whole,
                    whole ? gap : Optional.of(gap.orElse(Gap.INCOMPLETE)),
                    missing);
        }

        Content checked(Kind kind) {
            if (gap.isEmpty()
                    && value.parts().stream().anyMatch(part -> {
                        var declared = kind.parts().get(part.partType());
                        var by = part.by();
                        return declared != null && declared.hasWriter() && (by == null || by.time() == null);
                    }))
                return new Content(
                        value, writers, fieldAuthors, authors, withheld, Optional.of(Gap.INCOMPLETE), missing);
            return this;
        }
    }

    /**
     * One result over connections.
     *
     * @param from for a relation, the parts of the item that state it
     * @param fields for a relation, what the provider says about it besides its two ends
     */
    @NamedInterface(name = "integrations", propagate = false)
    record Located(long connectionId, Address address, List<ItemContent.PartRef> from, Map<String, String> fields) {
        public Located(long connectionId, Address address) {
            this(connectionId, address, List.of(), Map.of());
        }

        public Located {
            from = List.copyOf(from);
            fields = Map.copyOf(fields);
            if (connectionId <= 0) throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Matches(List<Located> items, Optional<Gap> gap, Optional<Page> next, Optional<String> completeAt) {
        public Matches {
            items = List.copyOf(items);
            coverage(gap, next, completeAt);
        }

        public static Matches gap(Gap gap) {
            return new Matches(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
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
        if (imports.size() != 1) return Matches.gap(Gap.UNSUPPORTED);
        var access = imports.getFirst();
        var result = query(access, find);
        return new Matches(
                result.items().stream()
                        .map(item -> new Located(access.parameters().connectionId(), item))
                        .toList(),
                result.gap(),
                result.next(),
                result.completeAt());
    }

    Map<String, Kind> kinds();

    /** Find returns items. Search returns parts of the root, each with its own version. */
    Candidates query(ItemAccess<A> access, Query query);

    /**
     * Stable identifier of the exact permitted projection. Empty means this reader cannot open the address. The
     * address is an item, the parts of one type or one part. It never has a location.
     */
    Optional<String> visibility(ItemAccess<A> access, Address address);

    /**
     * Whether the source withdrew its list of readers only to read it again. Nobody can open the item until then. A
     * source that withdraws access only together with the fact that ends it keeps this answer.
     */
    default boolean confirmsReaders(ItemAccess<A> access, Address address) {
        return false;
    }

    /**
     * Each comment of the item as a message of its thread. Leave out what only some readers of the item can open,
     * such as an internal note. See {@link AwayException}.
     */
    default Optional<Messages> messages(ItemAccess<A> access, Address item) {
        return Optional.empty();
    }

    /**
     * True for a part with a narrower audience than the item, such as an internal note. The parts of a type that
     * holds such a part must leave it out, or be restricted too.
     */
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

    /**
     * For an item: its fields, people and the counts that need no further call. For a part type: each part in order.
     * For a key: this part. The framework cuts a location out of the part, and it picks the field that the address
     * names. An integration can supply a large field only for an address that names it.
     *
     * <p>The fields of an item can change while the item stays in its version. Then an item address can name the
     * version of the item or the version of its fields, and the answer names the version of its fields.
     */
    Answer open(ItemAccess<A> access, Address address);

    /**
     * The item with its saved versions from the newest, such as the revisions of a document. A commit is no version
     * of this sort: other items point to it, so it is a part.
     */
    default Answer versions(ItemAccess<A> access, Address item) {
        return Gap.UNSUPPORTED;
    }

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

    /**
     * The picture of one frame, attachment or file at the opened version. Check hosts on redirects and bound the
     * stream before buffering.
     */
    default ImageRead image(ItemAccess<A> access, Address address) {
        return Gap.UNSUPPORTED;
    }
}
