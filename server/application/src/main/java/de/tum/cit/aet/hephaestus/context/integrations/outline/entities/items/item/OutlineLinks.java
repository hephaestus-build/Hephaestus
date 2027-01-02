package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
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

    /** The links of a text to other documents. */
    static List<URI> links(URI origin, String markdown) {
        return references(origin, "-", markdown).links();
    }

    /** @param revision the version of the document, which is the version of each attachment */
    static References references(URI origin, String revision, String markdown) {
        var links = new ArrayList<URI>();
        var files = new LinkedHashMap<String, Part>();
        MARKDOWN.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                read(link.getDestination(), ItemContent.Format.FILE, caption(link));
                visitChildren(link);
            }

            @Override
            public void visit(Image image) {
                read(image.getDestination(), ItemContent.Format.IMAGE, caption(image));
            }

            private void read(String destination, ItemContent.Format format, String caption) {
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
                    var part = new Part(PartType.ATTACHMENT, id, revision, format, caption)
                            .links(format == ItemContent.Format.FILE ? List.of(uri) : List.of());
                    if (format == ItemContent.Format.IMAGE) files.put(id, part);
                    else files.putIfAbsent(id, part);
                } else if (parse(uri).isPresent()) links.add(uri);
            }
        });
        return new References(List.copyOf(links), List.copyOf(files.values()));
    }

    /**
     * @param part the comment that the link names. Empty for the document
     * @param version the saved version that the link names
     */
    record Destination(String slug, Optional<ItemContent.PartRef> part, Optional<String> version) {
        Address target(String item) {
            var document = Address.item(DocumentEvents.DOCUMENT.value(), item);
            var target = part.map(document::part).orElse(document);
            return version.map(target::at).orElse(target);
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
                    ? Optional.of(new Destination(
                            slug,
                            Optional.of(ItemContent.PartRef.of(PartType.COMMENT, comment.group(1))),
                            Optional.empty()))
                    : Optional.empty();
        }
        // A link into the history of a document names one of its saved versions.
        return Optional.of(new Destination(slug, Optional.empty(), Optional.ofNullable(doc.group(2))));
    }

    static @Nullable String document(@Nullable String origin, @Nullable String slug) {
        return slug != null && slug.matches("[\\p{L}\\p{N}_-]{1,512}") && origin != null
                ? origin.replaceAll("/+$", "") + "/doc/" + slug
                : null;
    }

    static URI link(URI origin, @Nullable String slug, Address address) {
        if (slug == null || !slug.matches("[a-zA-Z0-9_~-]+"))
            throw new IllegalArgumentException("Invalid document slug");
        var key = address.partKey().orElse(null);
        var suffix = key == null ? "" : address.is(PartType.COMMENT) ? "?commentId=" + key : "";
        return origin.resolve("/doc/" + slug + suffix);
    }
}
