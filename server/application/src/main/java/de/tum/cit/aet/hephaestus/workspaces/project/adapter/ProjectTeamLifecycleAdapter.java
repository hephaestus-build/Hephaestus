package de.tum.cit.aet.hephaestus.workspaces.project.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamMemberRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamJoinBlockRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamJoinBlocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberRemovalContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * What else changes project teams. A workspace purge deletes them and the workspace's join blocks, and the database
 * deletes their repository mappings with them. An account claim moves the absorbed account's teams after its
 * workspace memberships arrived and before the old ones are deleted, and moves its join blocks. Leaving a workspace
 * needs nothing here: the database deletes those rows with the membership. An admin's removal from the workspace
 * records a join block, so that no link that exists at the removal lets the person back. An erasure is
 * {@link ProjectTeamPersonDataCatalog}'s.
 */
@Component
// Orders the account absorption list, and the purge among the contributors that keep the default getOrder().
@Order(20)
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProjectTeamLifecycleAdapter
        implements WorkspacePurgeContributor, AccountAbsorptionContributor, MemberRemovalContributor {
    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final TeamJoinBlockRepository blocks;
    private final TeamJoinBlocks joinBlocks;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        blocks.deleteByWorkspaceId(workspaceId);
        teams.deleteByWorkspaceId(workspaceId);
    }

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        members.absorbAccount(claimedAccountId, unclaimedAccountId);
        blocks.absorbAccount(claimedAccountId, unclaimedAccountId);
    }

    @Override
    public void removedByAdmin(long workspaceId, long accountId) {
        joinBlocks.blockWorkspace(workspaceId, accountId);
    }
}
