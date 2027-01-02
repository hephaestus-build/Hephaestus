package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.About;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A revision identifies the text. A comment can change without changing that revision. Outline names the writers of a
 * page, not of a passage, so each of them is an author of its fields and of every part. A comment quotes the page.
 */
record OutlinePage(String item, String revision, Set<PersonIdentity> writers, long provider, String team) {
    /** The key of the one text of a document. */
    static final String TEXT = "text";

    /**
     * The document itself: its title, and its collection for a reader who can open the collection. The name of a
     * collection can change while the revision stays, so with a collection the fields have a version of their own.
     */
    Answer document(
            Address address, @Nullable String title, @Nullable String collection, Map<PartType, Integer> counts) {
        var fields = new HashMap<String, String>();
        if (title != null) fields.put("title", title);
        if (collection != null) fields.put("collection", collection);
        var version = collection == null
                ? revision
                : new CanonicalDigest().add(revision).add(collection).hex();
        if (address.version()
                .filter(asked -> !asked.equals(revision) && !asked.equals(version))
                .isPresent()) return Gap.UNAVAILABLE;
        var people = writers.stream()
                .sorted(Comparator.comparing(PersonIdentity::subject))
                .map(writer -> new ItemContent.Person(ItemContent.Person.AUTHOR, writer, null))
                .toList();
        return Content.by(writers, new ItemContent(item, version, fields, people, counts), writers, Optional.empty());
    }

    Answer text(Address address, URI origin, @Nullable String markdown) {
        if (markdown == null) return Gap.UNAVAILABLE;
        var references = OutlineLinks.references(origin, revision, markdown);
        if (address.is(PartType.ATTACHMENT))
            return select(address, revision, references.attachments(), writers, Optional.empty());
        var text = new Part(PartType.TEXT, TEXT, revision, ItemContent.Format.TEXT, markdown).links(references.links());
        return select(address, revision, List.of(text), writers, Optional.empty());
    }

    /** A reply is inside the first comment of its thread. A comment on a passage is about those words of the text. */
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
            if (address.partKey().isPresent() && !address.partKey().get().equals(row.id())) continue;
            var author = PersonIdentity.of(provider, row.author(), team);
            if (row.resolver() != null) people.add(PersonIdentity.of(provider, row.resolver(), team));
            var fields = new HashMap<String, String>();
            fields.put(PartList.THREAD, Objects.requireNonNullElse(row.parent(), row.id()));
            if (row.resolved() != null) fields.put("resolvedAt", row.resolved().toString());
            var part = new Part(PartType.COMMENT, row.id(), version, ItemContent.Format.TEXT, row.body())
                    .fields(fields)
                    .by(author, displayed(row.authorName()), row.created());
            if (row.parent() != null) part = part.in(PartRef.of(PartType.COMMENT, row.parent()));
            if (row.anchor() != null && !row.anchor().isBlank())
                part = part.about(new About(
                        PartRef.of(PartType.TEXT, TEXT),
                        Optional.of(Location.text(row.anchor())),
                        Optional.of(revision)));
            parts.add(part);
        }
        return select(address, digest.hex(), parts, people, listGap(address, parts, stored));
    }

    /** The saved revisions that Work holds, from the newest. The list is not complete when Outline has more. */
    Answer versions(Content document, List<Occurrence> rows, @Nullable Long stored) {
        var saved = new ArrayList<ItemContent.Version>();
        var people = new HashSet<>(document.writers());
        for (var row : rows) {
            if (!"REVISED".equals(row.kind())
                    || row.actor() == null
                    || row.eventId().isBlank()) continue;
            var author = PersonIdentity.of(provider, row.actor(), team);
            people.add(author);
            saved.add(new ItemContent.Version(row.eventId(), row.occurred(), author, null, null));
        }
        return new Content(
                document.value().with(saved),
                people,
                document.fieldAuthors(),
                Map.of(),
                false,
                stored != null && stored == saved.size() ? Optional.empty() : Optional.of(Gap.INCOMPLETE),
                Optional.empty());
    }

    /** A list is complete when Outline returned all of it and none of it is hidden. One entry is always whole. */
    private static Optional<Gap> listGap(Address address, List<Part> shown, @Nullable Long stored) {
        boolean whole = address.partKey().isPresent() || (stored != null && stored == shown.size());
        return whole ? Optional.empty() : Optional.of(Gap.INCOMPLETE);
    }

    private static @Nullable String displayed(@Nullable String name) {
        return name == null || name.isBlank() ? null : name;
    }

    /**
     * @param version the version of the parts together. One part that changes on its own answers with its version
     */
    private Answer select(
            Address address, String version, List<Part> parts, Set<PersonIdentity> people, Optional<Gap> gap) {
        if (address.partKey().isEmpty()) {
            if (address.version().filter(v -> !version.equals(v)).isPresent()) return Gap.UNAVAILABLE;
            return Content.by(writers, new ItemContent(item, version, parts), people, gap);
        }
        var key = address.partKey().get();
        var selected = parts.stream().filter(p -> key.equals(p.partKey())).toList();
        if (selected.size() != 1) return Gap.UNAVAILABLE;
        var own = selected.getFirst().version();
        if (address.version().filter(v -> !own.equals(v)).isPresent()) return Gap.UNAVAILABLE;
        return Content.by(writers, new ItemContent(item, own, selected), people, gap);
    }
}
