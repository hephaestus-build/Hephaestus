package de.tum.cit.aet.hephaestus.context.integrations.figma.queries;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardIndexer;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedWorkRepository;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturingMembers;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * An editor host may read its sender's own submission. Neither the host session nor the shared board
 * key proves current permission to edit the file or to open another sender's document.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FigmaSelectionReads {
    private final CapturingMembers members;
    private final CapturedWorkRepository captures;
    private final BoardIndexer indexer;

    /** Sequence orders activity on this board across senders. Keep it internal. */
    public record Selection(
            UUID version,
            int sequence,
            CapturedExtent extent,
            Instant capturedAt,
            Instant expiresAt,
            BoardIndexer.Selection submitted) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Selection> read(PersonAct act, long workspaceId, UUID boardKey, UUID versionId) {
        var host = CurrentAccount.principalOrNull();
        if (host == null
                || host.clientKind() != InstalledClientKind.FIGMA_PLUGIN
                || !Long.valueOf(workspaceId).equals(host.verifiedWorkspaceId())
                || act.client() != PersonAct.Client.INSTALLED
                || !act.session().equals(host.sessionId())
                || act.requireSelf() != host.accountId()) return Optional.empty();
        long sender = members.require(act, workspaceId);
        return captures.findAvailable(workspaceId, sender, versionId)
                .filter(row -> row.available()
                        && row.versionId().equals(versionId)
                        && ItemKind.CAPTURED_BOARD.equals(row.kind())
                        && row.sourceKey().equals(boardKey))
                .flatMap(row -> captures.findDocument(workspaceId, sender, versionId)
                        .filter(doc ->
                                indexer.normalizer().equals(doc.getNormalizerId() + "/" + doc.getNormalizerVersion()))
                        .map(doc -> new Selection(
                                versionId,
                                row.sequence(),
                                CapturedExtent.valueOf(row.extent()),
                                row.capturedAt(),
                                row.expiresAt(),
                                indexer.selection(doc.getContent()))));
    }
}
