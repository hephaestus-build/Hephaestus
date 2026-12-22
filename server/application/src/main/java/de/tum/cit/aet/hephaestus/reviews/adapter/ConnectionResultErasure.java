package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the practice results derived from the work that a connection brought, and their feedback, when the connection
 * ends (ADR 0024). The kind of the reviewed item names the family of its provider, so the results go also when their
 * mirrored source is already gone. {@link DerivedResultEraser} refuses to run without the workspace's context fence.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionResultErasure implements ConnectionDataErasure {
    private final PracticesPrivacyRepository rows;
    private final DerivedResultEraser eraser;

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() != IntegrationFamily.SUBMISSION;
    }

    @Override
    public Rows rows() {
        return Rows.DERIVED;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(IntegrationRef ref) {
        eraser.erase(ref.workspaceId(), derivedFrom(ref), AdviceStaleCause.WITHDRAWAL);
    }

    private List<UUID> derivedFrom(IntegrationRef ref) {
        return switch (ref.family()) {
            case SCM -> rows.scmResultIds(ref.workspaceId());
            case DOCUMENTATION -> rows.documentResultIds(ref.workspaceId());
            case MESSAGING -> rows.conversationResultIds(ref.workspaceId());
            case SUBMISSION ->
                throw new IllegalArgumentException("No result derives from a " + ref.kind() + " connection");
        };
    }
}
