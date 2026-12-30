package de.tum.cit.aet.hephaestus.work.integrations.gitlab.team;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitLab teams (subgroups).
 * <p>
 * Maps GitLab descendant group data to {@link Team} entities. Each subgroup
 * becomes a team with:
 * <ul>
 *   <li>{@code name} = display name (e.g., "alpha")</li>
 *   <li>{@code slug} = relative path from root group (e.g., "group1/alpha")</li>
 *   <li>{@code organization} = the connected group that stored the team first and still contains it</li>
 * </ul>
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTeamProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabTeamProcessor.class);

    private final TeamRepository teamRepository;

    public GitLabTeamProcessor(TeamRepository teamRepository) {
        this.teamRepository = teamRepository;
    }

    /**
     * Stores the connected group or one of its subgroups as a team. A new team, or one that no organization holds,
     * goes to {@code organization}. A team of another connected group stays there. The root team anchors the parent
     * chain and carries the staff-wide direct members that GitLab inherits down to every subgroup.
     *
     * @param group              the group that GitLab reports
     * @param organization       the organization of the connected group
     * @param leftOrganizationId the organization that the team is known to have left, or null if it left none
     * @return the persisted team, or null if the group cannot be read
     */
    @Transactional
    @Nullable
    public Team process(
            GitLabDescendantGroupResponse group, Organization organization, @Nullable Long leftOrganizationId) {
        if (!isReadable(group)) {
            log.warn("Skipped team processing: reason=unreadable");
            return null;
        }
        long nativeId = GitLabSyncConstants.extractNumericId(group.id());
        Organization holder = teamRepository
                .findByNativeIdAndProviderId(nativeId, organization.getProviderId())
                .map(Team::getOrganization)
                .filter(present -> !Objects.equals(present.getId(), leftOrganizationId))
                .orElse(organization);

        Team team = teamRepository.findOrCreateForWrite(nativeId, holder, slugIn(holder.getLogin(), group.fullPath()));
        if (team.getSlug() == null) {
            team.setSlug(group.fullPath());
        }

        // Update fields
        team.setName(group.name());
        team.setHtmlUrl(Objects.requireNonNull(group.webUrl()));
        team.setPrivacy(mapVisibility(group.visibility()));
        team.setLastSyncAt(Instant.now());

        if (group.description() != null) {
            team.setDescription(group.description());
        }
        updateParent(team, group);

        var saved = teamRepository.save(team);
        log.debug("Stored GitLab team: teamId={}", saved.getId());
        return saved;
    }

    /** A parent that GitLab does not show says nothing about the stored one. */
    private void updateParent(Team team, GitLabDescendantGroupResponse group) {
        Long parentNativeId = parentNativeId(group);
        if (parentNativeId != null) {
            team.setParentId(teamRepository
                    .findByNativeIdAndProviderId(parentNativeId, team.getProviderId())
                    .map(Team::getId)
                    .orElse(null));
        } else if (isTopLevel(group)) {
            team.setParentId(null);
        }
    }

    /** Whether the group has all that a team needs. */
    static boolean isReadable(@Nullable GitLabDescendantGroupResponse group) {
        return group != null
                && isGroupId(group.id())
                && group.fullPath() != null
                && group.name() != null
                && !group.name().isBlank()
                && group.webUrl() != null;
    }

    /** Whether GitLab reports no parent and the path has room for none. A path with a parent part has a hidden one. */
    static boolean isTopLevel(GitLabDescendantGroupResponse group) {
        return group.parent() == null && group.fullPath().indexOf('/') < 0;
    }

    /** The ID of the parent group, or null when it is missing or is not the ID of a group. */
    static @Nullable Long parentNativeId(GitLabDescendantGroupResponse group) {
        GitLabDescendantGroupResponse.ParentRef parent = group.parent();
        return parent == null || !isGroupId(parent.id()) ? null : GitLabSyncConstants.extractNumericId(parent.id());
    }

    private static boolean isGroupId(@Nullable String globalId) {
        if (globalId == null) {
            return false;
        }
        try {
            GitLabSyncConstants.extractNumericId(globalId);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Deletes a team by native ID and provider ID.
     */
    @Transactional
    public void delete(Long nativeId, Long providerId) {
        if (nativeId == null) {
            return;
        }

        teamRepository.findByNativeIdAndProviderId(nativeId, providerId).ifPresent(team -> {
            Long teamId = team.getId();
            String teamName = team.getName();

            team.clearMemberships();
            team.clearRepoPermissions();

            teamRepository.delete(team);
            log.info("Deleted GitLab team: teamId={}, name={}", teamId, teamName);
        });
    }

    /**
     * Maps GitLab visibility to Team privacy.
     * Private groups → SECRET, public/internal → VISIBLE.
     */
    static Team.Privacy mapVisibility(@Nullable String visibility) {
        if (visibility == null) {
            return Team.Privacy.VISIBLE;
        }
        return switch (visibility.toLowerCase(Locale.ROOT)) {
            case "private" -> Team.Privacy.SECRET;
            case "public", "internal" -> Team.Privacy.VISIBLE;
            default -> Team.Privacy.VISIBLE;
        };
    }

    /**
     * The label of a team in its organization: the path below the connected group, or the last segment for that group
     * itself. Null when the path lies outside, so that the stored label stays.
     * <p>
     * Example: {@code training.fixture.invalid/workshop/group1/alpha} in {@code training.fixture.invalid/workshop} is
     * {@code group1/alpha}.
     */
    static @Nullable String slugIn(String groupPath, String fullPath) {
        if (fullPath.equalsIgnoreCase(groupPath)) {
            return fullPath.substring(fullPath.lastIndexOf('/') + 1);
        }
        return fullPath.regionMatches(true, 0, groupPath + "/", 0, groupPath.length() + 1)
                ? fullPath.substring(groupPath.length() + 1)
                : null;
    }
}
