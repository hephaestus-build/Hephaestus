package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The boards that one member submitted, for that member only: nothing here says that somebody else sent a board too. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SubmittedBoards {
    private final CapturingMembers members;
    private final CapturedWorkRepository captures;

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

    /**
     * What {@code read} takes from the document of each submission. One that expired meanwhile, or that another version of
     * the plugin wrote, is absent.
     */
    public <T> Map<UUID, T> read(
            PersonAct act, long workspaceId, List<UUID> versions, String normalizer, Function<byte[], T> read) {
        long sender = members.require(act, workspaceId);
        if (versions.isEmpty()) return Map.of();
        var found = new HashMap<UUID, T>();
        // One document can have two megabytes, so only one is in memory at a time.
        try (var documents = captures.selections(workspaceId, sender, versions, normalizer)) {
            documents.forEach(document -> found.put(document.getVersion(), read.apply(document.getContent())));
        }
        return found;
    }
}
