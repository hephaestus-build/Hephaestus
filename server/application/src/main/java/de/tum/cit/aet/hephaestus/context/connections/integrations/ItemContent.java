package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What one address answers. An item answers its fields, its people and how many parts of a type it has. A part type
 * answers its parts in reading order, and a key one part. An attachment is a native reference, never an
 * authenticated URL.
 *
 * @param version for parts, the version of the item, or a digest of what was answered if they change on their own.
 *     For the item itself, the version of its fields, which can change while the item stays in its version
 * @param fields what the provider says about the item besides its parts, such as its title and its state
 * @param counts the number of parts of a type, only where it needs no further call
 * @param versions the saved versions of the item from the newest. Empty when they were not asked for, which does not
 *     say that there are none
 */
@NamedInterface(name = "integrations", propagate = false)
public record ItemContent(
        String item,
        String version,
        Map<String, String> fields,
        List<Person> people,
        Map<PartType, Integer> counts,
        Optional<List<Version>> versions,
        List<Part> parts) {
    public ItemContent(String item, String version, List<Part> parts) {
        this(item, version, Map.of(), List.of(), Map.of(), Optional.empty(), parts);
    }

    /** The item itself. */
    public ItemContent(
            String item,
            String version,
            Map<String, String> fields,
            List<Person> people,
            Map<PartType, Integer> counts) {
        this(item, version, fields, people, counts, Optional.empty(), List.of());
    }

    public ItemContent {
        fields = Map.copyOf(fields);
        people = List.copyOf(people);
        counts = Map.copyOf(counts);
        versions = versions.map(List::copyOf);
        parts = List.copyOf(parts);
        if (item.isBlank()
                || version.isBlank()
                || fields.keySet().stream().anyMatch(String::isBlank)
                || parts.stream().map(Part::ref).distinct().count() != parts.size()
                || counts.values().stream().anyMatch(count -> count < 0))
            throw new IllegalArgumentException("Content needs an item, a version and distinct keys");
    }

    /** The same item with its saved versions. */
    public ItemContent with(List<Version> saved) {
        return new ItemContent(item, version, fields, people, counts, Optional.of(saved), parts);
    }

    /** The value of a field of the item. */
    public Optional<String> field(String name) {
        return Optional.ofNullable(fields.get(name));
    }

    public Optional<Part> part(PartRef ref) {
        return parts.stream().filter(part -> part.ref().equals(ref)).findFirst();
    }

    /** How to read the content of a part. */
    @NamedInterface(name = "integrations", propagate = false)
    public enum Format {
        TEXT,
        CODE,
        TABLE,
        IMAGE,
        FILE,
        UNREADABLE
    }

    /**
     * Who wrote a part and when.
     *
     * @param time null if the provider has not said it yet. The writer still counts, so name them without it
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Written(
            PersonIdentity writer,
            @Nullable String name,
            @Nullable Instant time) {
        public Written {
            if (writer == null || (name != null && name.isBlank()))
                throw new IllegalArgumentException("Invalid writer");
        }
    }

    /**
     * One saved state of an item, such as a revision of a document. It is no part: the version of an address names it.
     *
     * @param authorName the name of the author, as the provider shows it
     * @param name the name that a person gave the version
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Version(
            String id,
            @Nullable Instant time,
            @Nullable PersonIdentity author,
            @Nullable String authorName,
            @Nullable String name) {
        public Version {
            if (id.isBlank() || (authorName != null && authorName.isBlank()) || (name != null && name.isBlank()))
                throw new IllegalArgumentException("Invalid version");
        }

        @Override
        public String toString() {
            return "Version[" + id + "]";
        }
    }

    /**
     * A relation of an item to an actor with its role: {@code author}, {@code merged_by}, {@code closed_by},
     * {@code reviewer}, {@code assignee} or {@code member}. The writer of a part is on the part.
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Person(
            String role, PersonIdentity identity, @Nullable String name) {
        public static final String AUTHOR = "author";
        public static final String MERGED_BY = "merged_by";
        public static final String CLOSED_BY = "closed_by";
        public static final String REVIEWER = "reviewer";
        public static final String ASSIGNEE = "assignee";
        public static final String MEMBER = "member";

        public Person {
            if (role.isBlank() || identity == null || (name != null && name.isBlank()))
                throw new IllegalArgumentException("Invalid person");
        }

        @Override
        public String toString() {
            return "Person[" + role + "]";
        }
    }

    /** A part of the same item. Only the integration reads the key. */
    @NamedInterface(name = "integrations", propagate = false)
    public record PartRef(PartType partType, String partKey) {
        public PartRef {
            if (partKey.isBlank()) throw new IllegalArgumentException("A part needs a key");
        }

        public static PartRef of(PartType type, String key) {
            return new PartRef(type, key);
        }
    }

    /** What a part is about: another part of the item, a passage in it, and the version that the passage is in. */
    @NamedInterface(name = "integrations", propagate = false)
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    public record About(PartRef part, Optional<Location> location, Optional<String> version) {
        public About(PartRef part) {
            this(part, Optional.empty(), Optional.empty());
        }

        public About {
            if (version.filter(String::isBlank).isPresent()) throw new IllegalArgumentException("Empty version");
        }
    }

    /**
     * One thing inside an item, never a list.
     *
     * @param version the version to cite the part with: its own if it changes on its own, else that of the item
     * @param content the words of the part
     * @param fields what the provider says about the part besides its words, such as the thread of a comment
     * @param by who wrote the part and when
     * @param parent the part that this part is inside
     * @param about what the part was written about. It never changes
     * @param aboutNow the same target in the current version of the item. Null when it is gone or the tool has none
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Part(
            PartType partType,
            String partKey,
            String version,
            Format format,
            String content,
            Map<String, String> fields,
            @Nullable Written by,
            @Nullable PartRef parent,
            @Nullable About about,
            @Nullable About aboutNow,
            List<URI> links) {
        public Part(PartType partType, String partKey, String version, Format format, String content) {
            this(partType, partKey, version, format, content, Map.of(), null, null, null, null, List.of());
        }

        public Part {
            fields = Map.copyOf(fields);
            links = List.copyOf(links);
            if (partKey.isBlank()
                    || version.isBlank()
                    || fields.keySet().stream().anyMatch(String::isBlank)
                    || (about == null && aboutNow != null)) throw new IllegalArgumentException("Invalid part");
        }

        public PartRef ref() {
            return new PartRef(partType, partKey);
        }

        public Part at(String revision) {
            return new Part(partType, partKey, revision, format, content, fields, by, parent, about, aboutNow, links);
        }

        public Part fields(Map<String, String> values) {
            return new Part(partType, partKey, version, format, content, values, by, parent, about, aboutNow, links);
        }

        public Part by(PersonIdentity writer, @Nullable String name, @Nullable Instant time) {
            var written = new Written(writer, name, time);
            return new Part(
                    partType, partKey, version, format, content, fields, written, parent, about, aboutNow, links);
        }

        public Part in(PartRef container) {
            return new Part(partType, partKey, version, format, content, fields, by, container, about, aboutNow, links);
        }

        /** What the part was written about, for a tool that keeps one target. */
        public Part about(About subject) {
            return new Part(partType, partKey, version, format, content, fields, by, parent, subject, null, links);
        }

        public Part about(About original, @Nullable About current) {
            return new Part(partType, partKey, version, format, content, fields, by, parent, original, current, links);
        }

        public Part links(List<URI> found) {
            return new Part(partType, partKey, version, format, content, fields, by, parent, about, aboutNow, found);
        }

        /** The passage at this location with what surrounds it. Empty when this version does not have it. */
        public Optional<Part> passage(Location location) {
            return Passages.cut(this, location)
                    .map(text -> new Part(
                            partType, partKey, version, format, text, Map.of(), by, parent, about, aboutNow,
                            List.of()));
        }

        /** The first location of this text in the part, for an answer of search. */
        public Optional<Location> find(String text) {
            return Passages.find(this, text);
        }

        /** True when the part, or one of its fields as {@code name: value}, has exactly these words. */
        public boolean says(String quote) {
            if (quote.isBlank() || format == Format.UNREADABLE) return false;
            return content.contains(quote)
                    || fields.entrySet().stream()
                            .anyMatch(field -> quote.equals(field.getKey() + ": " + field.getValue()));
        }

        /** A part can hold private words, so a log line names only its type. */
        @Override
        public String toString() {
            return "Part[" + partType.wire() + "]";
        }
    }

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>|\\[\\]()\\x22]+");

    public static List<URI> urls(String text) {
        var links = new ArrayList<URI>();
        var match = URL.matcher(text);
        while (match.find()) {
            try {
                String found = match.group();
                while (!found.isEmpty() && ".,:;!?".indexOf(found.charAt(found.length() - 1)) >= 0)
                    found = found.substring(0, found.length() - 1);
                var uri = URI.create(found);
                if (uri.getHost() != null && uri.getRawUserInfo() == null) links.add(uri);
            } catch (IllegalArgumentException malformed) {
                // Invalid text is not a link.
            }
        }
        return links;
    }

    /**
     * Where a link leads, without reading it. The key is stable within this origin and names the item. The part is
     * kept apart from the identity of the item.
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Destination(String key, Optional<PartRef> part, Optional<String> version) {
        public Destination(String key) {
            this(key, Optional.empty(), Optional.empty());
        }

        public Destination {
            if (key.isBlank()) throw new IllegalArgumentException("Invalid destination");
        }

        /** A link can hold a private address, so a log line names only the part type. */
        @Override
        public String toString() {
            return "Destination[" + part.map(ref -> ref.partType().wire()).orElse("item") + "]";
        }
    }

    @NamedInterface(name = "spi", propagate = false)
    public interface Links<A extends AccessParameters> {
        /** Native shorthand and relative references in a stored text part. */
        default List<URI> references(URI origin, URI source, String text) {
            return List.of();
        }

        /** Parse only stable native identifiers. The item need not have arrived yet. */
        default Optional<Destination> destination(URI origin, URI link) {
            return Optional.empty();
        }

        /** The framework has matched the configured origin. Never fetch the URL. */
        Optional<Address> parse(ItemAccess<A> access, URI origin, URI link);

        URI link(ItemAccess<A> access, URI origin, Address target);
    }
}
