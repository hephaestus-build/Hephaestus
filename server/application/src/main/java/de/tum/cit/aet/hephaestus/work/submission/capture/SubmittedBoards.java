package de.tum.cit.aet.hephaestus.work.submission.capture;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.integrations.figma.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What one member submitted from FigJam, for that member only: nothing here says that somebody else sent a board too. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SubmittedBoards {
    private final CapturingMembers members;
    private final CapturedWorkRepository captures;
    private final FigmaSelectionIndexer indexer;

    public record Submission(
            long itemId,
            UUID version,
            @Nullable String title,
            CapturedExtent extent,
            Instant submittedAt,
            Instant expiresAt) {}

    /** Every submission that is still stored, newest first. */
    public List<Submission> all(PersonAct act, long workspaceId) {
        long sender = members.require(act, workspaceId);
        return captures.submissions(workspaceId, sender, ItemKind.CAPTURED_BOARD).stream()
                .map(row -> new Submission(
                        row.itemId(),
                        row.version(),
                        row.title(),
                        CapturedExtent.valueOf(row.extent()),
                        row.capturedAt(),
                        row.expiresAt()))
                .toList();
    }

    /** How many sections and sticky notes each submission has. One that expired meanwhile is absent. */
    public Map<UUID, FigmaSelectionIndexer.Size> sizes(PersonAct act, long workspaceId, List<UUID> versions) {
        long sender = members.require(act, workspaceId);
        if (versions.isEmpty()) return Map.of();
        var sizes = new HashMap<UUID, FigmaSelectionIndexer.Size>();
        // One document can have two megabytes, so only one is in memory at a time.
        try (var documents = captures.selections(workspaceId, sender, versions, indexer.normalizer())) {
            documents.forEach(document -> sizes.put(document.getVersion(), indexer.size(document.getContent())));
        }
        return sizes;
    }

    /** What one submission shows. Null if it expired. */
    public FigmaSelectionIndexer.@Nullable Layout layout(PersonAct act, long workspaceId, UUID version) {
        long sender = members.require(act, workspaceId);
        return captures.findDocument(workspaceId, sender, version)
                .filter(document -> indexer.normalizer()
                        .equals(document.getNormalizerId() + "/" + document.getNormalizerVersion()))
                .map(document -> indexer.layout(document.getContent()))
                .orElse(null);
    }
}
