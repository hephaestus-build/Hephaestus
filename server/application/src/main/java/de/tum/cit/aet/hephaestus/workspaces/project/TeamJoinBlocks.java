package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The join blocks that an admin's removal writes, and the join's check of them. A block is written only for an
 * account that is unclaimed, active or blocked, read under a share lock until the caller's transaction ends: an
 * erasure marks the account first, so a block either commits before the erasure clears its store or is never written.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamJoinBlocks {
    private final TeamJoinBlockRepository blocks;
    private final AccountDirectory accounts;

    /** Records an admin's removal of the person from the workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void blockWorkspace(long workspaceId, long accountId) {
        if (accounts.holdForRetention(accountId)) blocks.blockWorkspace(workspaceId, accountId);
    }

    /** Records an admin's removal of the person from one team. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void blockTeam(long workspaceId, long accountId, UUID teamId) {
        if (accounts.holdForRetention(accountId)) blocks.blockTeam(workspaceId, accountId, teamId);
    }

    /** Whether a removal refuses this person's join through the team's link: see the repository's query. */
    public boolean blocksLink(long workspaceId, long accountId, UUID teamId) {
        return blocks.blocksLink(workspaceId, accountId, teamId);
    }

    /** Ends the blocks of a team that its removal takes away. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteOfTeam(long workspaceId, UUID teamId) {
        blocks.deleteOfTeam(workspaceId, teamId);
    }
}
