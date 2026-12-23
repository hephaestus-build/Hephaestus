package de.tum.cit.aet.hephaestus.work.scm.gitlab.team;

import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupResponse;
import java.time.Instant;
import java.util.Locale;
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
 *   <li>{@code organization} = root group full path (e.g., "training.fixture.invalid/workshop")</li>
 * </ul>
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTeamProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabTeamProcessor.class);

    private final TeamRepository teamRepository;
    private final OrganizationRepository organizationRepository;

    public GitLabTeamProcessor(TeamRepository teamRepository, OrganizationRepository organizationRepository) {
        this.teamRepository = teamRepository;
        this.organizationRepository = organizationRepository;
    }

    /**
     * Processes a GitLab descendant group into a Team entity (upsert).
     *
     * @param group         the GraphQL descendant group response
     * @param rootFullPath  the root group full path (workspace account login)
     * @param providerId    the connected GitLab instance
     * @return the persisted Team, or null if the input is invalid or no organization has the root path
     */
    @Transactional
    @Nullable
    public Team process(GitLabDescendantGroupResponse group, String rootFullPath, long providerId) {
        if (group == null
                || group.id() == null
                || group.fullPath() == null
                || group.name() == null
                || group.webUrl() == null
                || group.name().isBlank()) {
            log.warn("Skipped team processing: reason=nullOrMissingId");
            return null;
        }

        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(group.id());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped team processing: reason=invalidGlobalId, gid={}", group.id());
            return null;
        }

        if (isWithoutOrganization(rootFullPath, providerId)) {
            return null;
        }

        String slug = computeRelativePath(group.fullPath(), rootFullPath);

        Team team = teamForWrite(nativeId, providerId, group.fullPath(), rootFullPath, slug);

        // Update fields
        team.setName(group.name());
        team.setHtmlUrl(group.webUrl());
        team.setPrivacy(mapVisibility(group.visibility()));
        team.setLastSyncAt(Instant.now());

        if (group.description() != null) {
            team.setDescription(group.description());
        }

        var saved = teamRepository.save(team);
        log.debug("Stored GitLab team: teamId={}", saved.getId());
        return saved;
    }

    /**
     * Processes the root group as a Team entity (upsert).
     * <p>
     * Mirrors {@link #process(GitLabDescendantGroupResponse, String, long)} but
     * sources data from {@link GitLabGroupResponse} (which is what the {@code GetGroup}
     * query returns for a single group by fullPath). The root team anchors the
     * parent chain for descendants and carries the staff-wide direct members
     * (instructors, TAs, group access tokens) that GitLab inherits down to every
     * subgroup — they belong on the root, not replicated into every child.
     *
     * @param group         the root group payload
     * @param rootFullPath  the root group full path (also the Team.organization)
     * @param providerId    the connected GitLab instance
     * @return the persisted Team, or null if the input is invalid or no organization has the root path
     */
    @Transactional
    @Nullable
    public Team processRoot(GitLabGroupResponse group, String rootFullPath, long providerId) {
        if (group == null
                || group.id() == null
                || group.fullPath() == null
                || group.name() == null
                || group.webUrl() == null) {
            log.warn("Skipped root team processing: reason=nullOrMissingId");
            return null;
        }

        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(group.id());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped root team processing: reason=invalidGlobalId, gid={}", group.id());
            return null;
        }

        if (isWithoutOrganization(rootFullPath, providerId)) {
            return null;
        }

        String slug = rootSlug(group.fullPath());

        Team team = teamForWrite(nativeId, providerId, group.fullPath(), rootFullPath, slug);

        team.setName(group.name());
        team.setHtmlUrl(group.webUrl());
        team.setPrivacy(mapVisibility(group.visibility()));
        team.setLastSyncAt(Instant.now());

        if (group.description() != null) {
            team.setDescription(group.description());
        }

        var saved = teamRepository.save(team);
        log.debug("Stored GitLab root team: teamId={}", saved.getId());
        return saved;
    }

    /**
     * The row of the team with this ID. The teams of a group move with its path, so a row below a path that no group has
     * now was written by a sync that read the earlier path. It moves to the present one. A row below another group stays
     * there: only a sync of that group finds out whether the team left it.
     */
    private Team teamForWrite(long nativeId, long providerId, String fullPath, String rootFullPath, String slug) {
        teamRepository
                .findByNativeIdAndProviderId(nativeId, providerId)
                .filter(team -> !isAtOrBelow(fullPath, team.getOrganization()))
                .filter(team -> team.getOrganization() == null
                        || organizationRepository
                                .findByLoginIgnoreCaseAndProviderId(team.getOrganization(), providerId)
                                .isEmpty())
                .ifPresent(team -> teamRepository.moveForWrite(team, providerId, rootFullPath, slug));
        return teamRepository.findOrCreateForWrite(nativeId, providerId, rootFullPath, slug);
    }

    /**
     * Only the organization at a path shows whose teams the rows below that path are, so no team is stored before the
     * project sync stored the organization. The next team sync lists the team again.
     */
    private boolean isWithoutOrganization(String rootFullPath, long providerId) {
        if (organizationRepository
                .findByLoginIgnoreCaseAndProviderId(rootFullPath, providerId)
                .isPresent()) {
            return false;
        }
        log.warn("Skipped team processing: reason=organizationNotStored, groupPath={}", rootFullPath);
        return true;
    }

    private static boolean isAtOrBelow(String fullPath, @Nullable String groupPath) {
        return groupPath != null && (fullPath + "/").regionMatches(true, 0, groupPath + "/", 0, groupPath.length() + 1);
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
     * Computes the relative path from the root group.
     * <p>
     * Example: fullPath = "training.fixture.invalid/workshop/group1/alpha",
     * rootFullPath = "training.fixture.invalid/workshop"
     * → returns "group1/alpha"
     */
    static String computeRelativePath(String fullPath, String rootFullPath) {
        if (fullPath.startsWith(rootFullPath + "/")) {
            return fullPath.substring(rootFullPath.length() + 1);
        }
        // Fallback: return the full path if it doesn't start with root
        return fullPath;
    }

    /**
     * Slug for the root Team: the last segment of its fullPath. Chosen so the
     * {@code (provider_id, organization, slug)} unique constraint still holds
     * when descendant teams (whose slugs are the relative path below the root)
     * share the same organization.
     */
    static String rootSlug(@Nullable String fullPath) {
        if (fullPath == null || fullPath.isBlank()) {
            return "";
        }
        int idx = fullPath.lastIndexOf('/');
        return idx < 0 ? fullPath : fullPath.substring(idx + 1);
    }
}
