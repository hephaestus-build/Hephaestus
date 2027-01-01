package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNamespaceErasures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Repeats the instance admin's namespace remedy as a person erasure's step, which records no fact and no audit event. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class NamespaceErasureRecoveryAdapter implements RestoredNamespaceErasures {
    private final ErasedNamespaces namespaces;

    @Override
    @Transactional
    public void eraseAgain(long workspaceId, List<Long> connectionIds) {
        namespaces.eraseSelected(new TreeMap<>(Map.of(workspaceId, connectionIds)));
    }
}
