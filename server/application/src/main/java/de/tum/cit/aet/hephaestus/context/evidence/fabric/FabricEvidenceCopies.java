package de.tum.cit.aet.hephaestus.context.evidence.fabric;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceCopies;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FabricEvidenceCopies implements EvidenceCopies {
    private final FabricLayout layout;
    private final PersonDataCopyFence fence;

    @Override
    public PersonDataCopyFence.Lease capture(long workspaceId) {
        return layout.spool().capture(workspaceId, fence::capture);
    }

    @Override
    public Copy directory(long workspaceId) throws IOException {
        return layout.spool().directory(workspaceId);
    }

    @Override
    public int removeAbandoned() {
        return layout.spool().reconcile();
    }
}
