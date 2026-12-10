package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.ProjectTeamJoinLinkRepository;
import de.tum.cit.aet.hephaestus.project.ProjectTeamMemberRepository;
import de.tum.cit.aet.hephaestus.project.ProjectTeamRepository;
import de.tum.cit.aet.hephaestus.project.TeamJoinBlockRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamProjectRecoveryAdapter implements RestoredTeamProjects {
    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final ProjectTeamJoinLinkRepository links;
    private final TeamJoinBlockRepository blocks;

    @Override
    public void removeAgain(long workspaceId, UUID teamId) {
        teams.removeIfStanding(workspaceId, teamId);
        // As a staff removal does: a removed team takes no join, so its blocks go too.
        blocks.deleteOfTeam(workspaceId, teamId);
    }

    @Override
    public void removeMemberAgain(long workspaceId, UUID teamId, long accountId) {
        members.deleteMember(workspaceId, teamId, accountId);
    }

    @Override
    public void removeDepartedAgain(long workspaceId, long accountId) {
        members.deleteMemberOfWorkspace(workspaceId, accountId);
    }

    @Override
    public void forgetJoinLinks() {
        links.deleteAllLinks();
    }
}
