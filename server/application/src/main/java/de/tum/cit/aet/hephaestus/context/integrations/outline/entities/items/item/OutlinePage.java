package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Byline;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A revision identifies the text. A comment can change without changing that revision. Outline names the writers of a
 * page, not of a passage, so each of them is an author of every part. A comment quotes the page.
 */
record OutlinePage(String item, String revision, Set<PersonIdentity> writers, long provider, String team) {
    private static Part text(String place, String value) {
        return new Part(place, ItemContent.Kind.TEXT, value, List.of());
    }

    Answer body(Address address, URI origin, @Nullable String title, @Nullable String markdown) {
        if (markdown == null) return Gap.UNAVAILABLE;
        var references = OutlineLinks.references(origin, markdown);
        if (address.part().equals("attachments")) {
            var files = references.attachments();
            return select(address, revision, files, writers, Optional.empty());
        }
        var parts = new ArrayList<Part>();
        if (title != null) parts.add(text("title", title));
        parts.add(new Part("text", ItemContent.Kind.TEXT, markdown, references.links()));
        return select(address, revision, parts, writers, Optional.empty());
    }

    Answer collection(Address address, @Nullable String name) {
        if (name == null || address.member().isPresent()) return Gap.REFUSED;
        return select(
                address,
                new CanonicalDigest().add(revision).add(name).hex(),
                List.of(text("name", name)),
                writers,
                Optional.empty());
    }

    Answer comments(Address address, List<Comment> rows, @Nullable Long stored) {
        var parts = new ArrayList<Part>();
        var people = new HashSet<>(writers);
        var digest = new CanonicalDigest().add(revision);
        for (var row : rows) {
            var version = new CanonicalDigest()
                    .add(row.id())
                    .add(row.author())
                    .addNullable(row.authorName())
                    .add(row.created().toString())
                    .add(row.updated().toString())
                    .addNullable(row.parent())
                    .add(row.body())
                    .addNullable(row.anchor())
                    .addNullable(row.resolver())
                    .addNullable(row.resolved() == null ? null : row.resolved().toString())
                    .hex();
            digest.add(version);
            if (address.member().isPresent() && !address.member().get().equals(row.id())) continue;
            var author = PersonIdentity.of(provider, row.author(), team);
            if (row.resolver() != null) people.add(PersonIdentity.of(provider, row.resolver(), team));
            var body = new StringBuilder();
            if (row.parent() != null)
                body.append("parentCommentId: ").append(row.parent()).append('\n');
            if (row.anchor() != null)
                body.append("anchorText: ").append(row.anchor()).append('\n');
            if (row.resolved() != null)
                body.append("resolvedAt: ").append(row.resolved()).append('\n');
            body.append(row.body());
            parts.add(new Part(
                    row.id(),
                    ItemContent.Kind.TEXT,
                    body.toString(),
                    List.of(),
                    new Byline(author, displayed(row.authorName()), row.created(), version)));
        }
        return select(address, digest.hex(), parts, people, listGap(address, parts, stored));
    }

    Answer revisions(Address address, List<Occurrence> rows, @Nullable Long stored) {
        var parts = new ArrayList<Part>();
        var people = new HashSet<>(writers);
        var digest = new CanonicalDigest().add(revision);
        for (var row : rows) {
            if (!"REVISED".equals(row.kind())
                    || row.actor() == null
                    || row.eventId().isBlank()) continue;
            digest.add(row.eventId())
                    .add(row.actor())
                    .addNullable(row.actorName())
                    .add(row.occurred().toString());
            if (address.member().isPresent() && !address.member().get().equals(row.eventId())) continue;
            var author = PersonIdentity.of(provider, row.actor(), team);
            parts.add(new Part(
                    row.eventId(),
                    ItemContent.Kind.TEXT,
                    row.occurred().toString(),
                    List.of(),
                    new Byline(author, displayed(row.actorName()), row.occurred(), row.eventId())));
        }
        return select(address, digest.hex(), parts, people, listGap(address, parts, stored));
    }

    /** A list is complete when Outline returned all of it and none of it is hidden. One entry is always whole. */
    private static Optional<Gap> listGap(Address address, List<Part> shown, @Nullable Long stored) {
        boolean whole = address.member().isPresent() || (stored != null && stored == shown.size());
        return whole ? Optional.empty() : Optional.of(Gap.INCOMPLETE);
    }

    private static @Nullable String displayed(@Nullable String name) {
        return name == null || name.isBlank() ? null : name;
    }

    private Answer select(
            Address address, String version, List<Part> parts, Set<PersonIdentity> people, Optional<Gap> gap) {
        if (address.version().filter(v -> !version.equals(v)).isPresent()) return Gap.UNAVAILABLE;
        if (address.member().isPresent()) {
            var member = address.member().get();
            var selected = parts.stream().filter(p -> member.equals(p.place())).toList();
            if (selected.isEmpty()) return Gap.UNAVAILABLE;
            return Content.by(writers, new ItemContent(item, version, selected), people, gap);
        }
        return Content.by(writers, new ItemContent(item, version, parts), people, gap);
    }
}
