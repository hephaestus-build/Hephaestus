package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRepairRelease;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ConnectionProviderRepairRepository.OwnerRow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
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
public class ProviderResourceRepairAdminService {
    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionResources resources;
    private final ProviderResourceRepairs coordination;
    private final ProviderResourceRegistrations registrations;
    private final ConfigAuditPort audit;
    private final WorkspaceSummaryQuery workspaces;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRepairAdminService(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionResources resources,
            ProviderResourceRepairs coordination,
            ProviderResourceRegistrations registrations,
            ConfigAuditPort audit,
            WorkspaceSummaryQuery workspaces) {
        this.repairs = repairs;
        this.references = references;
        this.resources = resources;
        this.coordination = coordination;
        this.registrations = registrations;
        this.audit = audit;
        this.workspaces = workspaces;
    }

    @Transactional(readOnly = true)
    public OffsetPageDTO<ProviderResourceRepairDTO> list(long workspaceId, long connectionId, int page, int size) {
        var repairsPage =
                references.readForConnection(workspaceId, connectionId, PageRequest.of(page, size, Sort.by("id")));
        var replacements = references.readConnectionReplacementCandidates(
                workspaceId,
                connectionId,
                repairsPage.stream().map(row -> row.id()).toList());
        var current = current(repairsPage, replacements);
        return OffsetPageDTO.from(repairsPage.map(row -> ProviderResourceRepairDTO.from(
                row,
                List.of(),
                replacementInUse(row, replacements, current),
                release(
                        row.state(),
                        SecurityUtils.isSuperAdmin()
                                ? ProviderResourceRepairRelease.AVAILABLE
                                : ProviderResourceRepairRelease.INSTANCE_ADMIN_ONLY))));
    }

    /** What each candidate connection holds, read once: one connection can replace several resources of a page. */
    private Map<Long, List<Resource>> current(Page<ProviderResourceRepairView> page, List<OwnerRow> candidates) {
        var kinds = page.stream()
                .collect(Collectors.toMap(
                        ProviderResourceRepairView::id, row -> row.resource().kind()));
        return candidates.stream()
                .collect(Collectors.toMap(
                        OwnerRow::connectionId,
                        owner -> resources.current(Objects.requireNonNull(kinds.get(owner.repairId())), owner),
                        (first, same) -> first));
    }

    private boolean replacementInUse(
            ProviderResourceRepairView repair, List<OwnerRow> candidates, Map<Long, List<Resource>> current) {
        return candidates.stream()
                .filter(owner -> owner.repairId().equals(repair.id()))
                .anyMatch(owner -> resources.replaces(
                        Objects.requireNonNull(current.get(owner.connectionId())), repair.resource()));
    }

    /** It reads the hooks of several workspaces, each in its own transaction, so it has none itself. */
    @RequireInstanceAdmin
    @WorkspaceAgnostic("Instance admins can see every unresolved fence, including orphan identities")
    public OffsetPageDTO<ProviderResourceRepairDTO> listInstance(int page, int size) {
        var repairsPage = repairs.readPage(PageRequest.of(page, size, Sort.by("createdAt", "id")));
        var owners =
                references.readOwners(repairsPage.stream().map(row -> row.id()).toList());
        var owningWorkspaces = workspaces.findAllByIds(
                owners.stream().map(owner -> owner.workspaceId()).toList());
        var replacements = references.readReplacementCandidates(
                repairsPage.stream().map(row -> row.id()).toList());
        var current = current(repairsPage, replacements);
        return OffsetPageDTO.from(repairsPage.map(row -> {
            var holding = owners.stream()
                    .filter(owner -> owner.repairId().equals(row.id()))
                    .toList();
            return ProviderResourceRepairDTO.from(
                    row,
                    holding.stream()
                            .map(owner -> new ProviderResourceRepairDTO.OwnerDTO(
                                    owner.connectionId(),
                                    Objects.requireNonNull(owningWorkspaces.get(owner.workspaceId()))
                                            .slug()))
                            .toList(),
                    replacementInUse(row, replacements, current),
                    release(
                            row.state(),
                            holding.isEmpty()
                                    ? ProviderResourceRepairRelease.AVAILABLE
                                    : ProviderResourceRepairRelease.AT_CONNECTION));
        }));
    }

    private static ProviderResourceRepairRelease release(
            ProviderResourceRepair.State state, ProviderResourceRepairRelease onceRegistered) {
        return state == ProviderResourceRepair.State.REGISTERING
                ? ProviderResourceRepairRelease.REGISTERING
                : onceRegistered;
    }

    @Transactional
    @RequireInstanceAdmin
    public void release(
            long workspaceId, long connectionId, UUID repairId, ReleaseProviderResourceRepairRequestDTO confirmation) {
        var reference = references
                .findByWorkspaceIdAndConnection_IdAndRepair_Id(workspaceId, connectionId, repairId)
                .orElseThrow(() -> new NoSuchElementException("Provider repair not found"));
        coordination.coordinate(List.of(reference.getRepair().resource()));
        Objects.requireNonNull(entityManager).clear();
        reference = references
                .findByWorkspaceIdAndConnection_IdAndRepair_Id(workspaceId, connectionId, repairId)
                .orElseThrow(() -> new NoSuchElementException("Provider repair not found"));
        release(reference.getRepair(), confirmation);
    }

    @Transactional
    @RequireInstanceAdmin
    @WorkspaceAgnostic("An instance admin releases an orphan by its exact pseudonymous provider identity")
    public void releaseOrphan(UUID repairId, ReleaseProviderResourceRepairRequestDTO confirmation) {
        ProviderResourceRepair repair = repairs.findById(repairId).orElseThrow();
        coordination.coordinate(List.of(repair.resource()));
        Objects.requireNonNull(entityManager).clear();
        repair = repairs.findById(repairId).orElseThrow();
        if (!references.findByRepair_Id(repairId).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Release this fence from the connection's administration page.");
        }
        release(repair, confirmation);
    }

    private void release(ProviderResourceRepair repair, ReleaseProviderResourceRepairRequestDTO confirmation) {
        if (!confirmation.confirmedGone() || !repair.getIdentityHash().equals(confirmation.identityHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The provider identity or its removal confirmation does not match.");
        }
        if (repair.getState() == ProviderResourceRepair.State.REGISTERING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The provider registration is still in progress. Wait for its result before confirming removal.");
        }
        var resource = repair.resource();
        if (resource.type() == ResourceType.BOT_USER
                && repairs.existsByKindAndOriginAndResourceTypeAndParentId(
                        resource.kind(),
                        resource.origin(),
                        ResourceType.BOT_TOKEN,
                        resource.parentId() + "/" + resource.resourceId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Confirm and release the old bot-token removal before releasing its bot-user fence.");
        }
        CurrentAccount.requireId();
        registrations.clearCompletedHook(repair.getId(), resource);
        // The audit keeps confirmation and attribution, never a copy of the retained provider identifier.
        var owners = references.findByRepair_Id(repair.getId());
        if (owners.isEmpty()) {
            audit.record(new ConfigAuditEntry(
                    ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                    repair.getId().toString(),
                    null,
                    null,
                    new ReleaseSnapshot(repair.getId(), null, true)));
        } else {
            var auditedWorkspaces = new HashSet<Long>();
            for (var owner : owners) {
                if (auditedWorkspaces.add(owner.getWorkspaceId())) {
                    audit.record(new ConfigAuditEntry(
                            ConfigAuditEntityType.PROVIDER_RESOURCE_RELEASE,
                            repair.getId().toString(),
                            owner.getWorkspaceId(),
                            null,
                            new ReleaseSnapshot(
                                    repair.getId(), owner.getConnection().getId(), true)));
                }
            }
        }
        references.deleteAll(owners);
        repairs.delete(repair);
    }

    public record ReleaseSnapshot(UUID repairId, @Nullable Long connectionId, boolean confirmedGone)
            implements ConfigAuditSnapshot {}
}
