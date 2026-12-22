package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository.OwnerRow;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

@Service
@ConditionalOnServerRole
public class ProviderResourceCleanupAdminService {
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ConnectionResources resources;
    private final ProviderResourceOperations coordination;
    private final ProviderResourceRegistrations registrations;
    private final ConfigAuditPort audit;
    private final WorkspaceSummaryQuery workspaces;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceCleanupAdminService(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ConnectionResources resources,
            ProviderResourceOperations coordination,
            ProviderResourceRegistrations registrations,
            ConfigAuditPort audit,
            WorkspaceSummaryQuery workspaces) {
        this.operations = operations;
        this.references = references;
        this.resources = resources;
        this.coordination = coordination;
        this.registrations = registrations;
        this.audit = audit;
        this.workspaces = workspaces;
    }

    @Transactional(readOnly = true)
    public OffsetPageDTO<ProviderResourceCleanupDTO> list(long workspaceId, long connectionId, int page, int size) {
        var operationsPage =
                references.readForConnection(workspaceId, connectionId, PageRequest.of(page, size, Sort.by("id")));
        var replacements = references.readConnectionReplacementCandidates(
                workspaceId,
                connectionId,
                operationsPage.stream().map(row -> row.id()).toList());
        var current = current(operationsPage, replacements);
        return OffsetPageDTO.from(operationsPage.map(row -> ProviderResourceCleanupDTO.from(
                row,
                List.of(),
                replacementInUse(row, replacements, current),
                release(
                        row.state(),
                        SecurityUtils.isSuperAdmin()
                                ? ProviderResourceCleanupRelease.AVAILABLE
                                : ProviderResourceCleanupRelease.INSTANCE_ADMIN_ONLY))));
    }

    /** What each candidate connection holds, read once: one connection can replace several resources of a page. */
    private Map<Long, List<Resource>> current(Page<ProviderResourceOperationView> page, List<OwnerRow> candidates) {
        var kinds = page.stream()
                .collect(Collectors.toMap(
                        ProviderResourceOperationView::id, row -> row.resource().kind()));
        return candidates.stream()
                .collect(Collectors.toMap(
                        OwnerRow::connectionId,
                        owner -> resources.current(Objects.requireNonNull(kinds.get(owner.operationId())), owner),
                        (first, same) -> first));
    }

    private boolean replacementInUse(
            ProviderResourceOperationView operation, List<OwnerRow> candidates, Map<Long, List<Resource>> current) {
        return candidates.stream()
                .filter(owner -> owner.operationId().equals(operation.id()))
                .anyMatch(owner -> resources.replaces(
                        Objects.requireNonNull(current.get(owner.connectionId())), operation.resource()));
    }

    /** It reads the webhooks of several workspaces, each in its own transaction, so it has none itself. */
    @RequireInstanceAdmin
    @WorkspaceAgnostic("Instance admins can see every unresolved fence, including orphan identities")
    public OffsetPageDTO<ProviderResourceCleanupDTO> listInstance(int page, int size) {
        var operationsPage = operations.readPage(PageRequest.of(page, size, Sort.by("createdAt", "id")));
        var owners = references.readOwners(
                operationsPage.stream().map(row -> row.id()).toList());
        var owningWorkspaces = workspaces.findAllByIds(
                owners.stream().map(owner -> owner.workspaceId()).toList());
        var replacements = references.readReplacementCandidates(
                operationsPage.stream().map(row -> row.id()).toList());
        var current = current(operationsPage, replacements);
        return OffsetPageDTO.from(operationsPage.map(row -> {
            var holding = owners.stream()
                    .filter(owner -> owner.operationId().equals(row.id()))
                    .toList();
            return ProviderResourceCleanupDTO.from(
                    row,
                    holding.stream()
                            .map(owner -> new ProviderResourceCleanupDTO.OwnerDTO(
                                    owner.connectionId(),
                                    Objects.requireNonNull(owningWorkspaces.get(owner.workspaceId()))
                                            .slug()))
                            .toList(),
                    replacementInUse(row, replacements, current),
                    release(
                            row.state(),
                            holding.isEmpty()
                                    ? ProviderResourceCleanupRelease.AVAILABLE
                                    : ProviderResourceCleanupRelease.AT_CONNECTION));
        }));
    }

    private static ProviderResourceCleanupRelease release(
            ProviderResourceOperation.State state, ProviderResourceCleanupRelease onceRegistered) {
        return state == ProviderResourceOperation.State.REGISTERING
                ? ProviderResourceCleanupRelease.REGISTERING
                : onceRegistered;
    }

    @Transactional
    @RequireInstanceAdmin
    public void release(
            long workspaceId,
            long connectionId,
            UUID operationId,
            ReleaseProviderResourceCleanupRequestDTO confirmation) {
        var reference = references
                .findByWorkspaceIdAndConnection_IdAndOperation_Id(workspaceId, connectionId, operationId)
                .orElseThrow(() -> notFound(operationId));
        coordination.coordinate(List.of(reference.getOperation().resource()));
        Objects.requireNonNull(entityManager).clear();
        reference = references
                .findByWorkspaceIdAndConnection_IdAndOperation_Id(workspaceId, connectionId, operationId)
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
        registrations.clearCompletedHook(operation.getId(), resource);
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
                            new ReleaseSnapshot(
                                    operation.getId(), owner.getConnection().getId(), true)));
                }
            }
        }
        references.deleteAll(owners);
        operations.delete(operation);
    }

    public record ReleaseSnapshot(
            UUID operationId, @Nullable Long connectionId, boolean confirmedGone) implements ConfigAuditSnapshot {}
}
