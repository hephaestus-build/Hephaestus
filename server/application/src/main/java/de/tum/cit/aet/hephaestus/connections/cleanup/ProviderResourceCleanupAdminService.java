package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Releases a removal after an instance admin confirmed that the resource is gone. */
@Service
@ConditionalOnServerRole
public class ProviderResourceCleanupAdminService {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ProviderResourceOperations coordination;
    private final ConfigAuditPort audit;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceCleanupAdminService(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ProviderResourceOperations coordination,
            ConfigAuditPort audit) {
        this.operations = operations;
        this.references = references;
        this.coordination = coordination;
        this.audit = audit;
    }

    @Transactional
    @RequireInstanceAdmin
    public void release(
            long workspaceId,
            long connectionId,
            UUID operationId,
            ReleaseProviderResourceCleanupRequestDTO confirmation) {
        var reference = references
                .findByWorkspaceIdAndConnectionIdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElseThrow(() -> notFound(operationId));
        coordination.coordinate(List.of(reference.getOperation().resource()));
        Objects.requireNonNull(entityManager).clear();
        reference = references
                .findByWorkspaceIdAndConnectionIdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElseThrow(() -> notFound(operationId));
        release(reference.getOperation(), confirmation);
    }

    @Transactional
    @RequireInstanceAdmin
    @WorkspaceAgnostic("An instance admin releases an orphan by its exact pseudonymous provider identity")
    public void releaseOrphan(UUID operationId, ReleaseProviderResourceCleanupRequestDTO confirmation) {
        ProviderResourceOperation operation = operations.findById(operationId).orElseThrow(() -> notFound(operationId));
        coordination.coordinate(List.of(operation.resource()));
        Objects.requireNonNull(entityManager).clear();
        operation = operations.findById(operationId).orElseThrow(() -> notFound(operationId));
        if (!references.findByOperation_Id(operationId).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Release this fence from the connection's administration page.");
        }
        release(operation, confirmation);
    }

    private static EntityNotFoundException notFound(UUID operationId) {
        return new EntityNotFoundException("Provider removal", operationId.toString());
    }

    private void release(ProviderResourceOperation operation, ReleaseProviderResourceCleanupRequestDTO confirmation) {
        if (!confirmation.confirmedGone() || !operation.getIdentityHash().equals(confirmation.identityHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The provider identity or its removal confirmation does not match.");
        }
        if (operation.getState() == ProviderResourceOperation.State.REGISTERING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The provider registration is still in progress. Wait for its result before confirming removal.");
        }
        var resource = operation.resource();
        if (resource.type() == ResourceType.BOT_USER
                && operations.existsByKindAndOriginAndResourceTypeAndParentId(
                        resource.kind(),
                        resource.origin(),
                        ResourceType.BOT_TOKEN,
                        resource.parentId() + "/" + resource.resourceId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Confirm and release the old bot-token removal before releasing its bot-user fence.");
        }
        CurrentAccount.requireId();
        // The audit keeps confirmation and attribution, never a copy of the retained provider identifier.
        var owners = references.findByOperation_Id(operation.getId());
        if (owners.isEmpty()) {
            audit.record(new ConfigAuditEntry(
                    ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                    operation.getId().toString(),
                    null,
                    null,
                    new ReleaseSnapshot(operation.getId(), null, true)));
        } else {
            var auditedWorkspaces = new HashSet<Long>();
            for (var owner : owners) {
                if (auditedWorkspaces.add(owner.getWorkspaceId())) {
                    audit.record(new ConfigAuditEntry(
                            ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                            operation.getId().toString(),
                            owner.getWorkspaceId(),
                            null,
                            new ReleaseSnapshot(operation.getId(), owner.getConnectionId(), true)));
                }
            }
        }
        references.deleteAll(owners);
        operations.delete(operation);
    }

    public record ReleaseSnapshot(
            UUID operationId, @Nullable Long connectionId, boolean confirmedGone) implements ConfigAuditSnapshot {}
}
