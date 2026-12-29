package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkspacePersonDTO.TeamNameDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.DirectoryWorkDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService.DirectoryMember;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class WorkspacePeopleService {
    private final MembershipService memberships;
    private final AccountReferenceService accounts;
    private final ConnectedProvider provider;
    private final WorkspaceQueries workspaces;
    private final WorkspaceAccessService access;
    private final WorkspaceTeamSettingsService teamSettings;
    private final WorkspacePeopleQueryRepository reads;
    private final ActivityPeopleService activity;
    private final ScmMemberRepository scmMembers;

    public List<MemberWorkDTO> openWork(long workspaceId) {
        var actors = scmMembers.visibleActors(workspaceId);
        var ids =
                actors.stream().map(ScmMemberRepository.VisibleActor::getUserId).collect(Collectors.toSet());
        var work = activity.directoryWork(workspaceId, ids, 50);
        return actors.stream()
                .map(actor -> new MemberWorkDTO(
                        actor.getUserId(),
                        actor.getName(),
                        Long.toString(actor.getAccountId()),
                        work.get(actor.getUserId())))
                .toList();
    }

    public Page<WorkspacePersonDTO> list(
            long workspaceId, @Nullable String query, @Nullable Long teamId, boolean withoutTeam, Pageable pageable) {
        var organization = workspaces.organizationId(workspaceId);
        Set<Long> excluded = excludedTeams(workspaceId, organization.orElse(null));
        var page = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 50), Sort.by("name"));
        if (teamId != null && (organization.isEmpty() || excluded.contains(teamId))) {
            return Page.empty(page);
        }
        var members = memberships.listDirectoryMembers(workspaceId, query, teamId, withoutTeam, excluded, page);
        var profiles = profiles(workspaceId, members.getContent(), organization.orElse(null), excluded, 1);
        return members.map(member -> Objects.requireNonNull(profiles.get(member.accountId())));
    }

    public WorkspacePersonDTO person(long workspaceId, String id) {
        boolean contributor = id.startsWith("scm-");
        long subjectId = personId(id, contributor);
        var organization = workspaces.organizationId(workspaceId).orElse(null);
        var excluded = excludedTeams(workspaceId, organization);
        if (contributor) {
            var member = provider.findIdentityProviderId(workspaceId)
                    .flatMap(providerId -> reads.accountForActor(workspaceId, providerId, subjectId));
            if (member.isPresent()) {
                return memberProfile(workspaceId, member.get(), organization, excluded);
            }
            var contributorProfile = activity.visibleContributor(workspaceId, subjectId);
            var actor = contributorProfile.person();
            return new WorkspacePersonDTO(
                    id,
                    actor.name() == null || actor.name().isBlank() ? actor.login() : actor.name(),
                    actor.login(),
                    actor.avatarUrl(),
                    actor.htmlUrl(),
                    subjectId,
                    contributorProfile.kind(),
                    false,
                    visibleTeams(organization, excluded, List.of(subjectId)).getOrDefault(subjectId, List.of()),
                    null);
        }
        return memberProfile(workspaceId, subjectId, organization, excluded);
    }

    private WorkspacePersonDTO memberProfile(
            long workspaceId, long accountId, @Nullable Long organization, Set<Long> excluded) {
        var member = memberships.directoryMember(workspaceId, accountId);
        if (!access.isAdmin() && (member.hidden() || member.left())) {
            throw new EntityNotFoundException("Person", accountId);
        }
        var profile = profiles(workspaceId, List.of(member), organization, excluded, 50)
                .get(accountId);
        if (profile == null) {
            throw new EntityNotFoundException("Person", accountId);
        }
        return profile;
    }

    private Map<Long, WorkspacePersonDTO> profiles(
            long workspaceId,
            List<DirectoryMember> members,
            @Nullable Long organization,
            Set<Long> excluded,
            int workLimit) {
        if (members.isEmpty()) return Map.of();
        var accountIds = members.stream().map(DirectoryMember::accountId).toList();
        var references = accounts.references(workspaceId, accountIds);
        var providerId = provider.findIdentityProviderId(workspaceId);
        var actors = providerId.map(id -> reads.actors(workspaceId, id, accountIds)).orElseGet(List::of).stream()
                .collect(Collectors.toMap(
                        WorkspacePeopleQueryRepository.Actor::getAccountId,
                        Function.identity(),
                        (first, next) -> first));
        var teams = visibleTeams(
                organization,
                excluded,
                actors.values().stream()
                        .map(WorkspacePeopleQueryRepository.Actor::getUserId)
                        .toList());
        var visible = members.stream()
                .filter(member -> !member.hidden() && !member.left())
                .map(member -> actors.get(member.accountId()))
                .filter(Objects::nonNull)
                .map(WorkspacePeopleQueryRepository.Actor::getUserId)
                .collect(Collectors.toSet());
        Map<Long, DirectoryWorkDTO> work =
                access.isMemberWithoutElevation() ? activity.directoryWork(workspaceId, visible, workLimit) : Map.of();
        var result = new LinkedHashMap<Long, WorkspacePersonDTO>();
        boolean admin = access.isAdmin();
        for (DirectoryMember member : members) {
            long accountId = member.accountId();
            var account = Objects.requireNonNull(references.get(accountId));
            if (!admin && account.status() != Account.Status.ACTIVE) {
                continue;
            }
            var actor = account.identities().isEmpty() ? null : actors.get(accountId);
            var teamNames = actor == null ? List.<TeamNameDTO>of() : teams.getOrDefault(actor.getUserId(), List.of());
            result.put(
                    accountId,
                    describe(account, member, actor, teamNames, actor == null ? null : work.get(actor.getUserId())));
        }
        return result;
    }

    private static WorkspacePersonDTO describe(
            AccountRefDTO account,
            DirectoryMember member,
            WorkspacePeopleQueryRepository.@Nullable Actor actor,
            List<TeamNameDTO> teams,
            @Nullable DirectoryWorkDTO work) {
        String login = actor == null ? null : actor.getLogin();
        String name = account.displayName();
        if (name == null || name.isBlank()) name = actor == null ? null : actor.getName();
        if (name == null || name.isBlank()) name = login == null ? "Unnamed account" : login;
        return new WorkspacePersonDTO(
                account.id(),
                name,
                login,
                actor == null ? account.avatarUrl() : actor.getAvatarUrl(),
                actor == null ? null : actor.getProfileUrl(),
                actor == null ? null : actor.getUserId(),
                actor == null
                        ? null
                        : actor.getAutomation() ? ActivityContributorKind.AUTOMATION : ActivityContributorKind.PERSON,
                member.left(),
                teams,
                work);
    }

    private Set<Long> excludedTeams(long workspaceId, @Nullable Long organization) {
        return organization == null || access.isAdmin()
                ? Set.of()
                : teamSettings.getExcludedTeamIds(workspaceId, organization, true);
    }

    private Map<Long, List<TeamNameDTO>> visibleTeams(
            @Nullable Long organization, Set<Long> excluded, Collection<Long> actors) {
        if (organization == null || actors.isEmpty()) return Map.of();
        var names = new LinkedHashMap<Long, List<TeamNameDTO>>();
        for (var team : reads.teams(organization, actors, excluded.isEmpty() ? List.of(-1L) : excluded)) {
            names.computeIfAbsent(team.getUserId(), ignored -> new ArrayList<>())
                    .add(new TeamNameDTO(team.getId(), team.getName()));
        }
        return names;
    }

    private static long personId(String id, boolean contributor) {
        try {
            long value = Long.parseLong(contributor ? id.substring(4) : id);
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
            // A malformed id and a person outside the workspace have the same response.
        }
        throw new EntityNotFoundException("Person", id);
    }
}
