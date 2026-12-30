package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** The two bounded lists share the document lock, retention and version. Entity loads need neither list. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OutlineActivityService {
    private final OutlineActivityQueries queries;
    private final ObjectMapper mapper;

    public void replace(
            Access grant,
            Selection selection,
            OutlineDocumentSnapshot doc,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions) {
        if (doc.version() == null || (comments.isEmpty() && revisions.isEmpty())) return;
        long workspaceId = grant.workspaceId();
        long connection = grant.connectionId();
        // confirmListed advanced the version once. Even a redaction between listing and lock invalidates this read.
        var body = queries.lockBody(workspaceId, connection, selection, doc, doc.version() + 1);
        if (body.isEmpty()) return;
        var discussion = comments.map(page -> {
            var entries = new LinkedHashMap<String, Comment>();
            for (var c : page) {
                entries.put(
                        c.id(),
                        new Comment(
                                c.id(),
                                c.parent(),
                                c.author(),
                                c.createdAt(),
                                c.updatedAt(),
                                c.body(),
                                uniqueAnchor(body.get(), c.anchor()),
                                c.resolvedAt(),
                                c.resolver()));
            }
            return encode(selection, doc, entries);
        });
        var history = revisions.map(page -> {
            var entries = new LinkedHashMap<String, Revision>();
            page.forEach(revision -> entries.put(revision.id(), revision));
            return encode(selection, doc, entries);
        });
        queries.replace(
                workspaceId, connection, doc.id(), doc.version() + 1, discussion.orElse(null), history.orElse(null));
    }

    private String encode(Selection selection, OutlineDocumentSnapshot doc, Map<String, ?> entries) {
        return mapper.writeValueAsString(Map.of(
                "registration",
                selection.registrationId(),
                "generation",
                selection.generation(),
                "revision",
                Objects.requireNonNull(doc.outlineRevision()),
                "entries",
                entries));
    }

    static @Nullable String uniqueAnchor(@Nullable String body, @Nullable String anchor) {
        if (body == null || anchor == null || anchor.isBlank()) return null;
        int first = body.indexOf(anchor);
        return first >= 0 && body.indexOf(anchor, first + 1) < 0 ? anchor : null;
    }

    /** Only the dated fact and its authors. A reply requires the same document's live parent. */
    public record Activity(
            long id,
            long revision,
            String kind,
            Instant at,
            String author,
            @Nullable String parentAuthor,
            @Nullable String resolver,
            long registration,
            long generation) {
        public List<String> subjects() {
            return Stream.of(author, parentAuthor, resolver)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
        }
    }

    public List<Activity> activity(long workspaceId, long connection, Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return queries.activity(workspaceId, connection, ids.toArray(Long[]::new));
    }

    /** The tombstone write has already advanced the version under this same lock. */
    public void withdraw(long workspaceId, long connection, Collection<Long> ids) {
        if (ids.isEmpty()) return;
        queries.withdraw(workspaceId, connection, ids.toArray(Long[]::new));
    }
}
