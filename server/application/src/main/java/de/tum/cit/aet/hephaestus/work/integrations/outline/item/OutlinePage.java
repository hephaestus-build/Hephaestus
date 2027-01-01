package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Occurrence;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A revision identifies the text. A comment can change without changing that revision. */
record OutlinePage(String item, String revision, Set<PersonIdentity> writers, long provider, String team) {
    private static Part text(String place, String value) {
        return new Part(place, ItemContent.Kind.TEXT, value, List.of());
    }

    Answer body(Address address, URI origin, @Nullable String title, @Nullable String markdown) {
        if (markdown == null) return Gap.UNAVAILABLE;
        var references = OutlineLinks.references(origin, markdown);
        if (address.part().equals("attachments")) {
            var files = references.attachments();
            // The references identify the files, but do not supply their contents as evidence.
            return select(
                    address,
                    revision,
                    files,
                    writers,
                    files.isEmpty() ? Optional.empty() : Optional.of(Gap.UNAVAILABLE));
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

    Answer comments(Address address, List<Comment> rows) {
        var parts = new ArrayList<Part>();
        var authors = new HashSet<>(writers);
        var digest = new CanonicalDigest().add(revision);
        for (var row : rows) {
            digest.add(row.id())
                    .add(row.author())
                    .add(row.updated().toString())
                    .addNullable(row.parent())
                    .add(row.body())
                    .addNullable(row.anchor())
                    .addNullable(row.resolver())
                    .addNullable(row.resolved() == null ? null : row.resolved().toString());
            if (address.member().isPresent() && !address.member().get().equals(row.id())) continue;
            authors.add(PersonIdentity.of(provider, row.author(), team));
            if (row.resolver() != null) authors.add(PersonIdentity.of(provider, row.resolver(), team));
            var body = new StringBuilder();
            if (row.parent() != null)
                body.append("parentCommentId: ").append(row.parent()).append('\n');
            if (row.anchor() != null)
                body.append("anchorText: ").append(row.anchor()).append('\n');
            if (row.resolved() != null)
                body.append("resolvedAt: ").append(row.resolved()).append('\n');
            body.append(row.body());
            parts.add(text(row.id(), body.toString()));
        }
        // A missing author or a partial refresh can hide a thread.
        return select(address, digest.hex(), parts, authors, Optional.of(Gap.INCOMPLETE));
    }

    Answer revisions(Address address, List<Occurrence> rows) {
        var parts = new ArrayList<Part>();
        var authors = new HashSet<>(writers);
        var digest = new CanonicalDigest().add(revision);
        for (var row : rows) {
            if (!"REVISED".equals(row.kind())
                    || row.actor() == null
                    || row.eventId().isBlank()) continue;
            digest.add(row.eventId()).add(row.actor()).add(row.occurred().toString());
            if (address.member().isPresent() && !address.member().get().equals(row.eventId())) continue;
            authors.add(PersonIdentity.of(provider, row.actor(), team));
            parts.add(text(row.eventId(), row.occurred().toString()));
        }
        return select(address, digest.hex(), parts, authors, Optional.of(Gap.INCOMPLETE));
    }

    private Answer select(
            Address address, String version, List<Part> parts, Set<PersonIdentity> authors, Optional<Gap> gap) {
        if (address.version().filter(v -> !version.equals(v)).isPresent()) return Gap.UNAVAILABLE;
        if (address.member().isPresent()) {
            var member = address.member().get();
            var selected = parts.stream().filter(p -> member.equals(p.place())).toList();
            if (selected.isEmpty()) return Gap.UNAVAILABLE;
            return new Content(new ItemContent(item, version, selected), authors, gap);
        }
        return new Content(new ItemContent(item, version, parts), authors, gap);
    }
}
