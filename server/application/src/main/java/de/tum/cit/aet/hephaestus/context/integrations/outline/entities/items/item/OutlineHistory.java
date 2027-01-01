package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Absent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Compared;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comparison;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentController.OutlineComparisonDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineWorkReader.Target;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentUsers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.DeferredUntilException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineHistory implements OutlineDocumentController.History {
    private final OutlineWorkReader documents;
    private final OutlineContent content;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<OutlineComparisonDTO> compare(long workspaceId, long reader, long itemId, UUID from, UUID to) {
        var target = documents.comparison(workspaceId, reader, itemId, from, to);
        if (target.isEmpty()) return Optional.empty();
        var asked = target.get();
        Compared answer;
        try {
            if (OutlineDocumentUsers.verified(content, asked.grant(), asked.access())
                    .filter(user -> !user.guest())
                    .isEmpty()) return Optional.empty();
            answer = content.compare(asked.grant(), asked.access().document(), from, to);
        } catch (OutlineApiException failure) {
            return Optional.empty();
        } catch (DeferredUntilException limited) {
            if (lost(target, workspaceId, reader, itemId, from, to)) return Optional.empty();
            throw limited;
        }
        if (lost(target, workspaceId, reader, itemId, from, to)) return Optional.empty();
        return switch (answer) {
            case Comparison pair ->
                Optional.of(new OutlineComparisonDTO(
                        EvidenceReader.plain(pair.before()), EvidenceReader.plain(pair.after())));
            case Absent _ -> Optional.empty();
            case Failed _ ->
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY, "Outline did not answer. Try again in a few minutes.");
        };
    }

    /** Only somebody who can still open both revisions learns that Outline did not answer, or limits the calls. */
    private boolean lost(Optional<Target> before, long workspaceId, long reader, long itemId, UUID from, UUID to) {
        return !documents.comparison(workspaceId, reader, itemId, from, to).equals(before);
    }
}
