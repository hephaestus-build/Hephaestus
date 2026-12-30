package de.tum.cit.aet.hephaestus.work.scm.domain.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team.Privacy;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Detailed information about a team including members, repositories, and labels")
public record TeamInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the team")
        Long id,

        @NonNull ProviderReference reference,
        @NonNull String kind,
        @NonNull String path,
        @NonNull String host,
        @NonNull Long providerId,
        @NonNull Long connectionId,
        @NonNull Long nativeId,
        @Nullable Instant lastSyncAt,
        @Nullable String webUrl,
        @Nullable String membershipUrl,
        @NonNull List<TeamRosterMemberDTO> roster,

        @NonNull @Schema(description = "Stable team key for URL filters")
        String slug,

        @Nullable @Schema(description = "ID of the parent team, if this is a sub-team")
        Long parentId,

        @Schema(description = "Description of the team") String description,

        @Schema(description = "Privacy level of the team (SECRET or VISIBLE)")
        Privacy privacy,

        @Schema(description = "Organization the team belongs to") @Nullable
        String organization,

        @NonNull @Schema(description = "Whether the team is hidden from workspace activity")
        Boolean hidden,

        @NonNull @Schema(description = "Repositories the team has access to")
        List<RepositoryInfoDTO> repositories,

        @NonNull @Schema(description = "Labels configured as filters for this team")
        List<LabelInfoDTO> labels,

        @NonNull @Schema(description = "Members of the team (excluding bots)")
        List<UserInfoDTO> members,

        @NonNull
        @Schema(
                description = "Members listed in `members`. Hidden members and bots are neither listed nor counted, so"
                        + " the count gives no unnamed person back by subtraction")
        Integer membershipCount,

        @NonNull @Schema(description = "Count of repository permissions")
        Integer repoPermissionCount) {
    public record Scope(Set<Long> hiddenRepoIds, Set<Long> monitoredRepoIds, Set<Long> hiddenMemberIds) {}

    /**
     * Creates a TeamInfoDTO from a Team entity using scope-specific settings.
     *
     * <p>This method applies scope-specific visibility and label settings,
     * enabling different configurations for the same team across multiple scopes.
     *
     * @param team the team entity
     * @param isHidden whether the team is hidden in this scope
     * @param scopeLabels labels configured as filters for this team in this scope
     * @param scope repositories and members visible in this workspace
     * @return the DTO with scope-specific settings applied
     */
    public static TeamInfoDTO fromTeamWithScopeSettings(
            Team team, boolean isHidden, Set<Label> scopeLabels, Scope scope, ScmReferences.Page page) {
        // A team's permissions span its whole organization; the workspace shows only the repositories it monitors.
        List<TeamRepositoryPermission> monitored = team.getRepoPermissions().stream()
                .filter(permission -> scope.monitoredRepoIds()
                        .contains(permission.getRepository().getId()))
                .toList();
        var source = Objects.requireNonNull(page.sources().get(team.getProviderId()));
        var organization = Objects.requireNonNull(team.getOrganization());
        var root = organization.getLogin();
        var node = source.manifest()
                .teamPage(
                        root,
                        team.getSlug(),
                        team.getNativeId().equals(organization.getNativeId()),
                        team.getParentId() != null);
        var own = team.getMemberships().stream()
                .filter(m -> m.getUser().getProviderId().equals(team.getProviderId())
                        && !User.Type.BOT.equals(m.getUser().getType())
                        && !scope.hiddenMemberIds().contains(m.getUser().getId()))
                .map(m -> new TeamRosterMemberDTO(
                        Objects.requireNonNull(UserInfoDTO.fromUser(m.getUser(), page)),
                        m.getUser().getNativeId(),
                        m.getNativeRole(),
                        m.getMembershipOrigin()))
                .toList();
        var roster = new LinkedHashMap<Long, TeamRosterMemberDTO>();
        own.forEach(member -> roster.put(member.user().id(), member));
        if (source.manifest().rootIsTeam()) {
            for (var inherited : team.getInheritedMembers()) {
                var user = inherited.getUser();
                if (!user.getProviderId().equals(team.getProviderId())
                        || user.getType() != User.Type.USER
                        || scope.hiddenMemberIds().contains(user.getId())) continue;
                var member = roster.get(user.getId());
                if (member == null
                        || "PROJECT".equals(member.origin())
                        || (member.nativeRole() != null
                                && source.manifest()
                                        .inheritedRoleIsHigher(inherited.getNativeRole(), member.nativeRole()))) {
                    roster.put(
                            user.getId(),
                            new TeamRosterMemberDTO(
                                    Objects.requireNonNull(UserInfoDTO.fromUser(user, page)),
                                    user.getNativeId(),
                                    inherited.getNativeRole(),
                                    "INHERITED"));
                }
            }
        }
        return new TeamInfoDTO(
                team.getId(),
                page.team(team.getProviderId(), team.getId(), team.getName(), team.getSlug()),
                node.kind(),
                node.path(),
                Objects.requireNonNull(source.origin().host()),
                team.getProviderId(),
                source.connectionId(),
                team.getNativeId(),
                team.getLastSyncAt(),
                source.pageUrl(node.address()),
                source.pageUrl(node.members()),
                List.copyOf(roster.values()),
                team.getSlug(),
                team.getParentId(),
                team.getDescription(),
                team.getPrivacy(),
                team.getOrganizationLogin(),
                isHidden,
                monitored.stream()
                        .map(permission -> RepositoryInfoDTO.from(
                                permission.getRepository(),
                                page,
                                true,
                                scope.hiddenRepoIds()
                                        .contains(permission.getRepository().getId())))
                        .toList(),
                scopeLabels.stream()
                        .map(label -> LabelInfoDTO.fromLabel(label, page, true))
                        .toList(),
                own.stream().map(TeamRosterMemberDTO::user).toList(),
                own.size(),
                monitored.size());
    }
}
