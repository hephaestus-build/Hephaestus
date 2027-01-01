package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;

/** Outline's stable links. A file reference gives no permission to fetch a file. */
final class OutlineLinks {
    private static final Parser MARKDOWN = Parser.builder().build();
    private static final String ID = "[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}";
    private static final Pattern FILE = Pattern.compile("/api/attachments\\.redirect\\?id=(" + ID + ")");
    private static final Pattern DOCUMENT = Pattern.compile("/(?:doc|d)/([a-zA-Z0-9_~-]+)(?:/history/(" + ID + "))?");
    private static final Pattern COMMENT = Pattern.compile("commentId=(" + ID + ")(?:&resolved=1)?");

    private OutlineLinks() {}

    private static String caption(Node node) {
        var caption = new StringBuilder();
        node.accept(new AbstractVisitor() {
            @Override
            public void visit(Text text) {
                caption.append(text.getLiteral());
            }
        });
        return caption.toString();
    }

    record References(List<URI> links, List<Part> attachments) {}

    static References references(URI origin, String markdown) {
        var links = new ArrayList<URI>();
        var files = new LinkedHashMap<String, Part>();
        MARKDOWN.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                read(link.getDestination(), ItemContent.Kind.FILE, caption(link));
                visitChildren(link);
            }

            @Override
            public void visit(Image image) {
                read(image.getDestination(), ItemContent.Kind.IMAGE, caption(image));
            }

            private void read(String destination, ItemContent.Kind kind, String caption) {
                URI uri;
                try {
                    uri = origin.resolve(destination);
                } catch (IllegalArgumentException invalid) {
                    return;
                }
                if (!origin.getScheme().equalsIgnoreCase(uri.getScheme())
                        || !origin.getRawAuthority().equalsIgnoreCase(uri.getRawAuthority())
                        || uri.getRawFragment() != null) return;
                var file = FILE.matcher(uri.getRawPath() + "?" + uri.getRawQuery());
                if (file.matches()) {
                    String id = file.group(1);
                    var part = new Part(id, kind, caption, kind == ItemContent.Kind.FILE ? List.of(uri) : List.of());
                    if (kind == ItemContent.Kind.IMAGE) files.put(id, part);
                    else files.putIfAbsent(id, part);
                } else if (parse(uri).isPresent()) links.add(uri);
            }
        });
        return new References(List.copyOf(links), List.copyOf(files.values()));
    }

    record Destination(String slug, String part, Optional<String> member) {
        Target target(String item) {
            return new Target(
                    new Address(DocumentEvents.DOCUMENT.value(), item, part, member, Optional.empty()),
                    Optional.empty());
        }
    }

    static Optional<Destination> parse(URI uri) {
        if (uri.getRawFragment() != null || uri.isOpaque()) return Optional.empty();
        var doc = DOCUMENT.matcher(uri.getRawPath());
        if (!doc.matches()) return Optional.empty();
        String slug = doc.group(1);
        String query = uri.getRawQuery();
        if (query != null) {
            var comment = COMMENT.matcher(query);
            return doc.group(2) == null && comment.matches()
                    ? Optional.of(new Destination(slug, "comments", Optional.of(comment.group(1))))
                    : Optional.empty();
        }
        var revision = Optional.ofNullable(doc.group(2));
        return Optional.of(new Destination(slug, revision.isPresent() ? "revisions" : "body", revision));
    }

    static @Nullable String document(@Nullable String origin, @Nullable String slug) {
        return slug != null && slug.matches("[\\p{L}\\p{N}_-]{1,512}") && origin != null
                ? origin.replaceAll("/+$", "") + "/doc/" + slug
                : null;
    }

    static URI link(URI origin, @Nullable String slug, Address address) {
        if (slug == null || !slug.matches("[a-zA-Z0-9_~-]+"))
            throw new IllegalArgumentException("Invalid document slug");
        var suffix = switch (address.part()) {
            case "comments" -> address.member().map(id -> "?commentId=" + id).orElse("");
            case "revisions" -> address.member().map(id -> "/history/" + id).orElse("");
            default -> "";
        };
        return origin.resolve("/doc/" + slug + suffix);
    }
}
