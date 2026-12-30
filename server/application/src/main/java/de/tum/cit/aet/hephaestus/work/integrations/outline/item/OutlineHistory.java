package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineComparisonController.OutlineComparisonDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineHistory implements OutlineComparisonController.History {
    private final OutlineWorkReader documents;
    private final OutlineContent content;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<OutlineComparisonDTO> compare(long workspaceId, long reader, long itemId, UUID from, UUID to) {
        return documents
                .comparison(workspaceId, reader, itemId, from, to)
                .flatMap(target -> content.compare(target.grant(), target.subject(), target.document(), from, to)
                        .filter(pair -> documents
                                .comparison(workspaceId, reader, itemId, from, to)
                                .filter(target::equals)
                                .isPresent())
                        .map(pair -> new OutlineComparisonDTO(
                                EvidenceReader.plain(pair.before()), EvidenceReader.plain(pair.after()))));
    }
}
