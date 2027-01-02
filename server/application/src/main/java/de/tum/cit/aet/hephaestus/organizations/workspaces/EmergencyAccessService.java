package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class EmergencyAccessService {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final EmergencyAccessRepository access;
    private final OrganizationJobs organizations;
    private final TransactionTemplate transactions;
    private final AdminPasskeyAccess passkeys;
    private final AuditLog audit;
    private final Clock clock;

    public record TargetDTO(
            @NonNull Long id, @NonNull String name, @NonNull String slug) {}

    public record EmergencyGrantDTO(
            @NonNull Long id,
            @NonNull Long workspaceId,

            @Schema(description = "The account of the instance admin. Absent if the account is deleted.") @Nullable
            Long actorId,

            @Schema(description = "Name of the instance admin. Absent if the account is deleted.") @Nullable
            String actorName,

            @Schema(description = "Why the instance admin needed access. Absent if the account is deleted.") @Nullable
            String reason,

            @NonNull Instant startedAt,
            @NonNull Instant expiresAt,
            @Nullable Instant endedAt) {
        static EmergencyGrantDTO from(EmergencyAccess grant, Map<Long, String> names) {
            var actor = grant.getInstanceAdminId();
            return new EmergencyGrantDTO(
                    grant.getId(),
                    grant.getWorkspaceId(),
                    actor,
                    actor == null ? null : names.get(actor),
                    grant.getReason(),
                    grant.getStartedAt(),
                    grant.getExpiresAt(),
                    grant.getEndedAt());
        }
    }

    @WorkspaceAgnostic("An instance admin chooses a team from the target organization before a grant exists")
    public List<TargetDTO> targets(long organization) {
        return target(organization)
                .call(() -> workspaces.findAllByKind(WorkspaceKind.TEAM).stream()
                        .filter(WorkspaceAdmission::admitsOwnerAppointment)
                        .map(w -> new TargetDTO(w.getId(), w.getDisplayName(), w.getWorkspaceSlug()))
                        .toList());
    }

    public List<EmergencyGrantDTO> history(long workspaceId) {
        return OrganizationJobs.workspace(workspaceId).call(() -> {
            var names = actorNames(workspaceId);
            return access.findByWorkspaceIdOrderByStartedAtDesc(workspaceId).stream()
                    .map(grant -> EmergencyGrantDTO.from(grant, names))
                    .toList();
        });
    }

    private Map<Long, String> actorNames(long workspaceId) {
        return access.actors(workspaceId).stream()
                .collect(Collectors.toMap(
                        EmergencyAccessRepository.Actor::getId, EmergencyAccessRepository.Actor::getName));
    }

    public EmergencyGrantDTO start(long organization, long workspaceId, String reason) {
        long actor = CurrentAccount.requireId();
        return change(organization, workspaceId, () -> {
            var team = team(workspaceId);
            var now = clock.instant();
            if (access.findByWorkspaceIdAndInstanceAdminIdAndEndedAtIsNullOrderById(workspaceId, actor).stream()
                    .anyMatch(grant -> grant.active(now))) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "End the current access before you start another one.");
            }
            var grant = access.saveAndFlush(new EmergencyAccess(team, actor, reason, now));
            // Check the actor on the first host in the same transaction that stores the grant.
            if (memberships
                    .emergencyRoute(workspaceId, actor)
                    .filter(r -> r.getGrantId() == grant.getId())
                    .isEmpty()) {
                throw new AccessDeniedException("Only a current instance admin can start emergency access.");
            }
            record(actor, grant, true);
            return EmergencyGrantDTO.from(grant, actorNames(workspaceId));
        });
    }

    public EmergencyGrantDTO end(long organization, long workspaceId, long grantId) {
        long actor = CurrentAccount.requireId();
        return change(organization, workspaceId, () -> {
            team(workspaceId);
            var now = clock.instant();
            var grant = access.findByWorkspaceIdAndInstanceAdminIdAndEndedAtIsNullOrderById(workspaceId, actor).stream()
                    .filter(g -> g.getId() == grantId && g.active(now))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Emergency access", grantId));
            grant.end(now);
            record(actor, grant, false);
            return EmergencyGrantDTO.from(grant, actorNames(workspaceId));
        });
    }

    private void record(long actor, EmergencyAccess grant, boolean started) {
        if (!audit.adminAction(
                new AdminAction.EmergencyAccessChanged(actor, grant.getWorkspaceId(), grant.getId(), started))) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the change. Try again.");
        }
    }

    private EmergencyGrantDTO change(long organization, long workspaceId, Supplier<EmergencyGrantDTO> operation) {
        var scope = target(organization);
        passkeys.requireEmergencyProof();
        return scope.call(() -> OrganizationJobs.workspace(workspaceId)
                .call(() -> Objects.requireNonNull(transactions.execute(status -> operation.get()))));
    }

    private ScopedValue.Carrier target(long id) {
        if (!SecurityUtils.isSuperAdmin()
                || OrganizationContext.current()
                        .filter(OrganizationContext::first)
                        .isEmpty()) {
            throw new AccessDeniedException("Open the first organization to manage the instance.");
        }
        var target = organizations.active(id).orElseThrow(() -> new EntityNotFoundException("Organization", id));
        return target.first() ? target.bind() : target.fromFirstHost();
    }

    private Workspace team(long workspaceId) {
        return workspaces
                .findByIdForUpdate(workspaceId)
                .filter(WorkspaceAdmission::admitsOwnerAppointment)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
    }
}
