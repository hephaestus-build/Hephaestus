package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.Owner;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.WithOwners;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What the admin pages read about unfinished removals. It releases a removal after an instance admin confirmed that the
 * resource is gone.
 */
@Service
@ConditionalOnServerRole
public class ProviderResourceCleanupAdminService {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ProviderResourceOwners owners;
    private final ProviderResourceOperations coordination;
    private final AuditLog audit;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceCleanupAdminService(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ProviderResourceOwners owners,
            ProviderResourceOperations coordination,
            AuditLog audit) {
        this.operations = operations;
        this.references = references;
        this.owners = owners;
        this.coordination = coordination;
        this.audit = audit;
    }

    /** The unfinished removals of a connection. The caller checked that its reader can open the workspace. */
    @Transactional(readOnly = true)
    public Page<ProviderResourceOperationView> ofConnection(long workspaceId, long connectionId, int page, int size) {
        return references.readForConnection(workspaceId, connectionId, PageRequest.of(page, size, Sort.by("id")));
    }

    @Transactional(readOnly = true)
    @RequireInstanceAdmin
    @WorkspaceAgnostic("Instance admins see each unresolved fence of their organization, and each orphan identity")
    public Page<WithOwners> ofInstance(int page, int size) {
        var removals = operations.readPage(PageRequest.of(page, size, Sort.by("createdAt", "id")));
        var held = owners
                .of(removals.stream().map(ProviderResourceOperationView::id).toList())
                .stream()
                .collect(Collectors.groupingBy(Owner::operationId));
        return removals.map(removal -> new WithOwners(removal, held.getOrDefault(removal.id(), List.of())));
    }

    @Transactional
    @RequireInstanceAdmin
    public void release(
            long workspaceId, long connectionId, UUID operationId, boolean confirmedGone, String identityHash) {
        var reference = references
                .findByWorkspaceIdAndConnectionIdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElseThrow(() -> notFound(operationId));
        coordination.coordinate(List.of(reference.getOperation().resource()));
        Objects.requireNonNull(entityManager).clear();
        reference = references
                .findByWorkspaceIdAndConnectionIdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElseThrow(() -> notFound(operationId));
        release(reference.getOperation(), confirmedGone, identityHash);
    }

    @Transactional
    @RequireInstanceAdmin
    @WorkspaceAgnostic("An instance admin releases an orphan by its exact pseudonymous provider identity")
    public void releaseOrphan(UUID operationId, boolean confirmedGone, String identityHash) {
        ProviderResourceOperation operation = operations.findById(operationId).orElseThrow(() -> notFound(operationId));
        coordination.coordinate(List.of(operation.resource()));
        Objects.requireNonNull(entityManager).clear();
        operation = operations.findById(operationId).orElseThrow(() -> notFound(operationId));
        if (operations.hasOwner(operationId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Release this fence from the connection's administration page.");
        }
        release(operation, confirmedGone, identityHash);
    }

    private static EntityNotFoundException notFound(UUID operationId) {
        return new EntityNotFoundException("Provider removal", operationId.toString());
    }

    private void release(ProviderResourceOperation operation, boolean confirmedGone, String identityHash) {
        if (!confirmedGone || !operation.getIdentityHash().equals(identityHash)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The provider identity or its removal confirmation does not match.");
        }
        if (operation.getState() == ProviderResourceOperationState.REGISTERING) {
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
        var held = owners.of(List.of(operation.getId()));
        if (held.isEmpty()) {
            audit.record(new ConfigAuditEntry(
                    ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                    operation.getId().toString(),
                    null,
                    null,
                    new ReleaseSnapshot(operation.getId(), null, true)));
        } else {
            var connections = new TreeMap<Long, Long>();
            for (var owner : held) connections.putIfAbsent(owner.workspaceId(), owner.connectionId());
            // A shared removal can start in one of its workspaces. Record the confirmation in each owner's trail.
            owners.in(connections.keySet(), workspace -> {
                audit.record(new ConfigAuditEntry(
                        ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                        operation.getId().toString(),
                        workspace,
                        null,
                        new ReleaseSnapshot(operation.getId(), connections.get(workspace), true)));
            });
        }
        owners.delete(operation.getId());
        operations.delete(operation);
    }

    public record ReleaseSnapshot(
            UUID operationId, @Nullable Long connectionId, boolean confirmedGone) implements ConfigAuditSnapshot {}
}
