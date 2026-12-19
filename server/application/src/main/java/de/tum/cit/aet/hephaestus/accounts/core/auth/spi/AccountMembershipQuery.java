package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.List;
import java.util.Optional;

public interface AccountMembershipQuery {
    List<MembershipView> membershipsForAccount(long accountId);

    List<Long> administratorAccountIds(long workspaceId);

    /** The active accounts that own the workspace now. */
    List<Long> ownerAccountIds(long workspaceId);

    /** The workspace's address and name, unless it is purged. */
    Optional<WorkspaceView> workspace(long workspaceId);

    boolean isAdministrator(long workspaceId, long accountId);

    /** Whether the account is active and has a membership of the workspace that it has not left. */
    boolean isActiveMember(long workspaceId, long accountId);

    boolean isActiveVisibleMember(long workspaceId, long accountId);

    /**
     * Whether the account is a current, visible member, holding its membership row until the caller's transaction ends:
     * a leave or a hide then commits after it. MANDATORY.
     */
    boolean holdActiveVisibleMember(long workspaceId, long accountId);

    record WorkspaceView(String workspaceSlug, String workspaceName) {}

    record MembershipView(Long workspaceId, String workspaceSlug, String workspaceName, Role role) {}

    enum Role {
        OWNER,
        ADMIN,
        MEMBER
    }
}
