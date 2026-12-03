package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectMemberDTO;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Who is in each team project, by name: the one place that names a team's current members. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamProjectRoster {

    private static final String UNNAMED = "Unnamed account";

    private final ProjectTeamMemberRepository members;
    private final AccountReferenceService accounts;

    /** Each standing team with its current members, by name. */
    List<TeamProjectDTO> describe(long workspaceId, List<ProjectTeamRepository.Standing> standing) {
        if (standing.isEmpty()) return List.of();
        var rows = members.findOfTeams(
                workspaceId,
                standing.stream().map(ProjectTeamRepository.Standing::id).toList());
        var references = accounts.references(
                workspaceId,
                rows.stream()
                        .map(ProjectTeamMemberRepository.TeamAccount::accountId)
                        .distinct()
                        .toList());
        var byTeam = rows.stream()
                .collect(Collectors.groupingBy(
                        ProjectTeamMemberRepository.TeamAccount::teamId,
                        Collectors.mapping(
                                row -> member(row.accountId(), references.get(row.accountId())), Collectors.toList())));
        var order = Comparator.comparing(TeamProjectMemberDTO::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(TeamProjectMemberDTO::accountId);
        return standing.stream()
                .map(team -> new TeamProjectDTO(
                        team.id(),
                        team.name(),
                        byTeam.getOrDefault(team.id(), List.of()).stream()
                                .sorted(order)
                                .toList()))
                .toList();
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
