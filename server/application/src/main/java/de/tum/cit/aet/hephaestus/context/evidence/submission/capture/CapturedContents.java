package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.NumberedElement;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.SubmittedDraftReader;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What one captured version holds, for the running review of that version. The elements are read again from the stored
 * document, as the capture read them. The owner comes from the stored row, and the read has a transaction of its own,
 * so it never binds an owner for its caller.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class CapturedContents {
    /** A stored document is read without its key, which only the capture needs. */
    private static final UUID BOARD_OF_NO_KEY = new UUID(0, 0);

    private final CapturedWorkRepository captures;
    private final SubmittedDraftReader reader;
    private final OwnerScope owners;

    /**
     * @param extent how much of the work the member sent
     * @param board empty when the document's normalizer gives none
     */
    public record Content(
            List<NumberedElement> elements,
            List<SnapshotIndex.Limitation> limitations,
            CapturedExtent extent,
            Optional<SnapshotBoard> board,
            Instant capturedAt) {}

    /** Check retained evidence without loading the submission or binding the owner in the caller's transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Instant> expiry(long workspaceId, CapturedVersionFacts.Fact version) {
        owners.ofJob(version.accountId());
        return captures.findExpiry(workspaceId, version.accountId(), version.workId(), version.versionId());
    }

    /** Empty when the version is not available any more. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Content> read(long workspaceId, CapturedVersionFacts.Fact version) {
        owners.ofJob(version.accountId());
        return captures.findDocument(workspaceId, version.accountId(), version.versionId())
                .map(stored -> {
                    var draft = draft(new ItemKind(version.kind()), stored);
                    var reading = reader.read(draft);
                    return new Content(
                            NumberedElement.of(reading.elements()),
                            reading.limitations(),
                            CapturedExtent.valueOf(stored.getExtent()),
                            reader.board(draft),
                            stored.getCapturedAt());
                });
    }

    /** The stored document as the draft that it came from, so that the same reader reads it again. */
    static BoardCaptures.Draft draft(ItemKind kind, CapturedWorkRepository.Document stored) {
        return new BoardCaptures.Draft(
                kind,
                stored.getNormalizerId() + "/" + stored.getNormalizerVersion(),
                stored.getContent(),
                null,
                BOARD_OF_NO_KEY);
    }
}
