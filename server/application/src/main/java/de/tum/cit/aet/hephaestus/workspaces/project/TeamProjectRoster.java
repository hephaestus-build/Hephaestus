package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.core.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetups;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectMemberDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectReviewSetupDTO;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Who is in each team project, by name, and the review setup that each team is offered: the one place that names a
 * team's current members and reads its setup.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamProjectRoster {

    private static final String UNNAMED = "Unnamed account";

    private final ProjectTeamMemberRepository members;
    private final AccountReferenceService accounts;
    private final TeamReviewSetups setups;

    /** Each standing team with its current members, by name, and its standing review setup. */
    List<TeamProjectDTO> describe(long workspaceId, List<ProjectTeamRepository.Standing> standing) {
        if (standing.isEmpty()) return List.of();
        var ids = standing.stream().map(ProjectTeamRepository.Standing::id).toList();
        var byTeam = membersByTeam(workspaceId, ids);
        var offered = setups.standingOf(workspaceId, ids);
        return standing.stream()
                .map(team -> new TeamProjectDTO(
                        team.id(),
                        team.name(),
                        byTeam.getOrDefault(team.id(), List.of()),
                        setup(offered.get(team.id()))))
                .toList();
    }

    /** The team's current members, by name, for a reader who needs no setup. */
    List<TeamProjectMemberDTO> membersOf(long workspaceId, UUID teamId) {
        return membersByTeam(workspaceId, List.of(teamId)).getOrDefault(teamId, List.of());
    }

    private Map<UUID, List<TeamProjectMemberDTO>> membersByTeam(long workspaceId, List<UUID> teamIds) {
        var rows = members.findOfTeams(workspaceId, teamIds);
        var references = accounts.references(
                workspaceId,
                rows.stream()
                        .map(ProjectTeamMemberRepository.TeamAccount::accountId)
                        .distinct()
                        .toList());
        var order = Comparator.comparing(TeamProjectMemberDTO::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(TeamProjectMemberDTO::accountId);
        return rows.stream()
                .collect(Collectors.groupingBy(
                        ProjectTeamMemberRepository.TeamAccount::teamId,
                        Collectors.collectingAndThen(
                                Collectors.mapping(
                                        row -> member(row.accountId(), references.get(row.accountId())),
                                        Collectors.toList()),
                                list -> list.stream().sorted(order).toList())));
    }

    private static @Nullable TeamProjectReviewSetupDTO setup(TeamReviewSetups.@Nullable Offered offered) {
        return offered == null ? null : new TeamProjectReviewSetupDTO(offered.setupId(), offered.practiceSlugs());
    }

    private static TeamProjectMemberDTO member(long accountId, @Nullable AccountRefDTO account) {
        if (account == null) return new TeamProjectMemberDTO(accountId, UNNAMED, null, null);
        String name = text(account.displayName());
        String login = null;
        for (var identity : account.identities()) {
            if (name == null) name = text(identity.displayName());
            if (login == null) login = text(identity.login());
        }
        return new TeamProjectMemberDTO(
                accountId,
                Objects.requireNonNullElse(name, Objects.requireNonNullElse(login, UNNAMED)),
                login,
                account.avatarUrl());
    }

    private static @Nullable String text(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
