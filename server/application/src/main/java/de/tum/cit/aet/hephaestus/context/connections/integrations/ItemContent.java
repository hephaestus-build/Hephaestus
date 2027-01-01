package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Parts in reading order. An attachment is a native reference, never an authenticated URL. */
@NamedInterface(name = "integrations", propagate = false)
public record ItemContent(String item, String version, List<Part> parts) {
    public ItemContent {
        parts = List.copyOf(parts);
        if (item.isBlank()
                || version.isBlank()
                || parts.stream().map(Part::place).distinct().count() != parts.size())
            throw new IllegalArgumentException("Content needs an item, a version and distinct places");
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Kind {
        TEXT,
        CODE,
        TABLE,
        IMAGE,
        FILE,
        FRAME,
        UNREADABLE
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Byline(PersonIdentity writer, @Nullable String name, Instant time, String version) {
        public Byline {
            if (writer == null || time == null || version.isBlank() || (name != null && name.isBlank()))
                throw new IllegalArgumentException("Invalid author or version");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Part(
            String place,
            Kind kind,
            String content,
            List<URI> links,
            @Nullable Byline byline) {
        public Part(String place, Kind kind, String content, List<URI> links) {
            this(place, kind, content, links, null);
        }

        private static final DateTimeFormatter DATE =
                DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH).withZone(ZoneOffset.UTC);
        private static final Pattern HUNK = Pattern.compile("^@@ -[0-9]+(?:,[0-9]+)? [+]([1-9][0-9]*)(?:,[0-9]+)? @@");

        /** A citation uses the visible passage. The opaque place remains the address for another read. */
        public String placeName(String section) {
            var name = section.replace('_', ' ').replace('-', ' ');
            if (kind == Kind.CODE) {
                var hunk = HUNK.matcher(content);
                return hunk.find() ? place + ", line " + hunk.group(1) : place;
            }
            if (byline != null) {
                var author = byline.name();
                return name + (author == null ? "" : " by " + author) + " on " + DATE.format(byline.time());
            }
            var line = content.lines().findFirst().orElse("").strip();
            if (kind == Kind.FRAME || kind == Kind.IMAGE || line.matches("#{1,6} .+")) {
                var title = line.replaceFirst("^#{1,6} ", "").strip();
                if (!title.isEmpty())
                    return title.substring(
                            0, title.offsetByCodePoints(0, Math.min(120, title.codePointCount(0, title.length()))));
            }
            return name;
        }

        public Part {
            links = List.copyOf(links);
            if (place.isBlank()) throw new IllegalArgumentException("A part needs a place");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Target(ItemParts.Address address, Optional<String> place) {
        public Target {
            if (place.filter(String::isBlank).isPresent()) throw new IllegalArgumentException("Empty link target");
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

    /** A stable link key within this origin. Keep a member and place separate from the item's identity. */
    @NamedInterface(name = "integrations", propagate = false)
    public record Destination(
            String key, String part, Optional<String> member, Optional<String> place, Optional<String> version) {
        public Destination(String key, String part) {
            this(key, part, Optional.empty(), Optional.empty(), Optional.empty());
        }

        public Destination {
            if (key.isBlank() || part.isBlank()) throw new IllegalArgumentException("Invalid destination");
        }

        /** A link can hold a private address, so a log line names only the part. */
        @Override
        public String toString() {
            return "Destination[part=" + part + "]";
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
        Optional<Target> parse(ItemAccess<A> access, URI origin, URI link);

        URI link(ItemAccess<A> access, URI origin, Target target);
        /** Empty when there is no unique match in this version. */
        Optional<String> locate(String place, ItemContent current);
    }
}
