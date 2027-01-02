package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location.Side;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
     * A relation of an item to an actor with its role. The writer of a part is on the part. Somebody who is not here is
     * not known: the tool names nobody, or this person chose No AI.
     */
    @NamedInterface(name = "integrations", propagate = false)
    public record Person(
            String role, PersonIdentity identity, @Nullable String name) {
        public static final String AUTHOR = "author";
        public static final String MERGED_BY = "merged_by";
        public static final String CLOSED_BY = "closed_by";
        public static final String ASSIGNEE = "assignee";

        /** Asked for a review that is not there yet. */
        public static final String REQUESTED_REVIEWER = "requested_reviewer";

        public static final String REVIEWER = "reviewer";
        public static final String APPROVER = "approver";

        /** Chose the answer of a discussion. */
        public static final String ANSWER_CHOSEN_BY = "answer_chosen_by";

        /** The one list of the roles. */
        static final Set<String> ROLES = Set.of(
                AUTHOR, MERGED_BY, CLOSED_BY, ASSIGNEE, REQUESTED_REVIEWER, REVIEWER, APPROVER, ANSWER_CHOSEN_BY);

        public Person {
            if (!ROLES.contains(role) || identity == null || (name != null && name.isBlank()))
                throw new IllegalArgumentException("Invalid person");
        }

        /** An author wrote what the item says. Any other person only did something to it. */
        boolean wrote() {
            return role.equals(AUTHOR);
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

    /**
     * Cuts a location out of a part and finds the first location of a text. A changed file is a unified diff. A frame has
     * one line for each node: indent, key of the node, type, words.
     */
    private static final class Passages {
        private static final Pattern HUNK = Pattern.compile("^@@ -([0-9]+)(?:,[0-9]+)? [+]([0-9]+)(?:,[0-9]+)? @@.*");
        private static final int AROUND_LINES = 3;
        private static final int CONTEXT = 32;

        private Passages() {}

        static Optional<String> cut(Part part, Location location) {
            if (part.format() == Format.UNREADABLE) return Optional.empty();
            // A region or a cell selects inside the part. Its passage is the part.
            var text = Optional.of(part.content());
            var side = location.side();
            var start = location.startLine();
            var end = location.endLine();
            if (side != null && start != null && end != null)
                text = text.flatMap(content -> part.partType().equals(PartType.CHANGED_FILE)
                        ? hunk(content, side, start, end)
                        : side == Side.NEW ? lines(content, start, end) : Optional.empty());
            var quote = location.quote();
            if (quote != null)
                text = text.flatMap(content -> {
                    int at = quoted(content, quote, location.quoteBefore(), location.quoteAfter());
                    if (at < 0) return Optional.empty();
                    // Lines are already the passage. Words alone get the lines around them.
                    return side != null ? Optional.of(content) : Optional.of(around(content, at, at + quote.length()));
                });
            return text;
        }

        static Optional<Location> find(Part part, String text) {
            if (text.isEmpty() || part.format() == Format.UNREADABLE) return Optional.empty();
            var lines = part.content().split("\n", -1);
            if (part.partType().equals(PartType.CHANGED_FILE)) {
                int before = 0;
                int after = 0;
                for (var line : lines) {
                    var hunk = HUNK.matcher(line);
                    if (hunk.matches()) {
                        before = Integer.parseInt(hunk.group(1));
                        after = Integer.parseInt(hunk.group(2));
                        continue;
                    }
                    if (before == 0 && after == 0) continue;
                    boolean removed = line.startsWith("-");
                    boolean added = line.startsWith("+");
                    if (!line.startsWith("\\") && index(line.isEmpty() ? line : line.substring(1), text) >= 0)
                        return Optional.of(
                                removed
                                        ? Location.lines(Side.OLD, before, before)
                                        : Location.lines(Side.NEW, after, after));
                    if (line.startsWith("\\")) continue;
                    if (!added) before++;
                    if (!removed) after++;
                }
                return Optional.empty();
            }
            if (part.partType().equals(PartType.FILE)) {
                for (int i = 0; i < lines.length; i++)
                    if (index(lines[i], text) >= 0) return Optional.of(Location.lines(Side.NEW, i + 1, i + 1));
                return Optional.empty();
            }
            var content = part.content();
            int at = index(content, text);
            if (at < 0) return Optional.empty();
            int end = at + text.length();
            return Optional.of(Location.text(
                    content.substring(at, end),
                    at == 0 ? null : content.substring(back(content, at), at),
                    end == content.length() ? null : content.substring(end, forward(content, end))));
        }

        private static int back(String content, int at) {
            int from = Math.max(0, at - CONTEXT);
            return from > 0 && Character.isLowSurrogate(content.charAt(from)) ? from + 1 : from;
        }

        private static int forward(String content, int end) {
            int to = Math.min(content.length(), end + CONTEXT);
            return to < content.length() && Character.isLowSurrogate(content.charAt(to)) ? to - 1 : to;
        }

        /** The place of these words. The words before and after choose between two places with the same words. */
        private static int quoted(String content, String quote, @Nullable String before, @Nullable String after) {
            for (int at = content.indexOf(quote); at >= 0; at = content.indexOf(quote, at + 1)) {
                if ((before == null || content.substring(0, at).endsWith(before))
                        && (after == null || content.startsWith(after, at + quote.length()))) return at;
            }
            return -1;
        }

        private static int index(String content, String text) {
            for (int at = 0; at + text.length() <= content.length(); at++)
                if (content.regionMatches(true, at, text, 0, text.length())) return at;
            return -1;
        }

        private static String around(String content, int from, int to) {
            int start = from;
            for (int seen = 0; start > 0; start--) if (content.charAt(start - 1) == '\n' && ++seen > 1) break;
            int end = to;
            for (int seen = 0; end < content.length(); end++) if (content.charAt(end) == '\n' && ++seen > 1) break;
            return content.substring(start, end);
        }

        private static Optional<String> lines(String content, int start, int end) {
            var lines = content.split("\n", -1);
            if (end > lines.length) return Optional.empty();
            int from = Math.max(1, start - AROUND_LINES);
            int to = Math.min(lines.length, end + AROUND_LINES);
            return Optional.of(String.join("\n", List.of(lines).subList(from - 1, to)));
        }

        /** The lines of one side with the lines around them, as a hunk with its own header. */
        private static Optional<String> hunk(String patch, Side side, int start, int end) {
            record Line(int before, int after, String text) {}
            var all = new ArrayList<Line>();
            int before = 0;
            int after = 0;
            for (var line : patch.split("\n", -1)) {
                var header = HUNK.matcher(line);
                if (header.matches()) {
                    before = Integer.parseInt(header.group(1));
                    after = Integer.parseInt(header.group(2));
                    continue;
                }
                if ((before == 0 && after == 0) || line.startsWith("\\")) continue;
                boolean removed = line.startsWith("-");
                boolean added = line.startsWith("+");
                if (!removed && !added && !line.startsWith(" ") && !line.isEmpty()) continue;
                all.add(new Line(added ? 0 : before, removed ? 0 : after, line));
                if (!added) before++;
                if (!removed) after++;
            }
            int first = -1;
            int last = -1;
            int found = 0;
            for (int i = 0; i < all.size(); i++) {
                int number = side == Side.OLD ? all.get(i).before() : all.get(i).after();
                if (number < start || number > end) continue;
                if (first < 0) first = i;
                last = i;
                found++;
            }
            if (found != end - start + 1) return Optional.empty();
            int from = Math.max(0, first - AROUND_LINES);
            int to = Math.min(all.size(), last + 1 + AROUND_LINES);
            var shown = all.subList(from, to);
            int oldStart = shown.stream()
                    .mapToInt(Line::before)
                    .filter(n -> n > 0)
                    .findFirst()
                    .orElse(0);
            int newStart = shown.stream()
                    .mapToInt(Line::after)
                    .filter(n -> n > 0)
                    .findFirst()
                    .orElse(0);
            long oldCount = shown.stream().filter(line -> line.before() > 0).count();
            long newCount = shown.stream().filter(line -> line.after() > 0).count();
            var text = new StringBuilder("@@ -" + oldStart + "," + oldCount + " +" + newStart + "," + newCount + " @@");
            for (var line : shown) text.append('\n').append(line.text());
            return Optional.of(text.toString());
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

        /** A link can hold a private address, so a log line says only what it leads to. */
        @Override
        public String toString() {
            return "Destination[" + (part.isPresent() ? "part" : "item") + "]";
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
