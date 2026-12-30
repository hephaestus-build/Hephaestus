package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.exception.InsufficientWorkspacePermissionsException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@OwnerScope.StoredOwnerOperation
@Service
@RequiredArgsConstructor
@Transactional
public class WorkspaceJoinLinks implements WorkspaceBoundPurge {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final WorkspaceJoinLinkRepository links;
    private final WorkspaceRepository workspaces;
    private final EntityManager entityManager;
    private final OwnerScope owners;
    private final MembershipDecisions decisions;
    private final MembershipByLink memberships;
    private final MembershipAudit audit;
    private final Removals removals;

    public record WorkspaceJoinLinkDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean available,

            @Nullable String token,
            @Nullable Instant expiresAt) {
        @Override
        public String toString() {
            return "WorkspaceJoinLinkDTO[redacted]";
        }
    }

    public record WorkspaceJoinPreviewDTO(
            @NonNull String workspaceSlug, @NonNull String displayName) {}

    record Invitation(Instant expiresAt) implements ConfigAuditSnapshot {}

    public WorkspaceJoinLinkDTO read(long workspaceId) {
        var workspace = lockForAdmin(workspaceId);
        if (memberships.membersFollowProviderRoster(workspace)) return new WorkspaceJoinLinkDTO(false, null, null);
        owners.ofWorkspaceJob(workspaceId);
        return links.current(workspaceId)
                .map(link -> new WorkspaceJoinLinkDTO(true, link.getToken(), link.getExpiresAt()))
                .orElseGet(() -> new WorkspaceJoinLinkDTO(true, null, null));
    }

    public WorkspaceJoinLinkDTO replace(long workspaceId) {
        var workspace = lockForAdmin(workspaceId);
        if (memberships.membersFollowProviderRoster(workspace)) throw refused();
        owners.ofWorkspaceJob(workspaceId);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        links.replace(workspaceId, token);
        var link = links.current(workspaceId).orElseThrow();
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.WORKSPACE_TOKEN, workspaceId, workspaceId, new Invitation(link.getExpiresAt())));
        return new WorkspaceJoinLinkDTO(true, token, link.getExpiresAt());
    }

    public void revoke(long workspaceId) {
        lockForAdmin(workspaceId);
        if (!revokeUnderLock(workspaceId)) throw refused();
    }

    public boolean revokeUnderLock(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        var current = links.current(workspaceId);
        current.ifPresent(link -> audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.WORKSPACE_TOKEN, workspaceId, workspaceId, new Invitation(link.getExpiresAt()))));
        links.revoke(workspaceId);
        return current.isPresent();
    }

    @Override
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        links.revoke(workspaceId);
    }

    // The workspace lock serializes removal, link rotation, roster changes and concurrent joins.
    public WorkspaceJoinPreviewDTO open(String slug, long accountId, @Nullable String token, boolean join) {
        if (token == null || !TOKEN.matcher(token).matches()) throw refused();
        long id = workspaces
                .findActiveIdBySlug(slug)
                .orElseThrow(WorkspaceJoinLinks::refused)
                .id();
        owners.ofWorkspaceJob(id);
        if (!links.admits(id, token)) throw refused();
        var workspace = lock(id);
        if (!slug.equals(workspace.getWorkspaceSlug())
                || memberships.membersFollowProviderRoster(workspace)
                || !removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)
                || !links.admits(id, token)) throw refused();
        if (join) memberships.join(id, accountId);
        return new WorkspaceJoinPreviewDTO(slug, workspace.getDisplayName());
    }

    private Workspace lockForAdmin(long id) {
        var workspace = lock(id);
        if (!decisions.actor(workspace).manages().contains(Membership.WorkspaceRole.ADMIN)) {
            throw new InsufficientWorkspacePermissionsException(
                    workspace.getWorkspaceSlug(), "Only a workspace admin can change an invitation link.");
        }
        return workspace;
    }

    private Workspace lock(long id) {
        var workspace = workspaces.findConnectableByIdForUpdate(id).orElseThrow(WorkspaceJoinLinks::refused);
        // A caller can have loaded this row before a concurrent roster designation committed.
        entityManager.refresh(workspace);
        if (workspace.isPersonal() || !WorkspaceAdmission.serves(workspace)) throw refused();
        return workspace;
    }

    private static EntityNotFoundException refused() {
        return new EntityNotFoundException("This link does not lead to a workspace you can join.");
    }
}
