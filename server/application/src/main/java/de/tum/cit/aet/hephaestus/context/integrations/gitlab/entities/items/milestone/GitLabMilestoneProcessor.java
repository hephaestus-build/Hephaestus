package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.PostgresStringUtils.sanitize;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor.parseGitLabTimestamp;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores GitLab milestones. A milestone of a group has one row for all projects below the group. Its row names no group
 * when the group is above the connected one, because that group is not stored.
 */
@Service
@RequiredArgsConstructor
public class GitLabMilestoneProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneProcessor.class);

    private final IdentityProviderLookup identityProviders;
    private final GitLabMilestoneRepository milestones;

    /**
     * Stores a milestone from a list or from a delivery.
     *
     * @param project the project whose list or delivery named it, or null for the list of a group
     * @param readStartedAt when the list was asked for, or null for a delivery
     * @return the stored milestone, or null if the answer does not say enough or is older than what holds its number
     */
    @Transactional
    public @Nullable GitLabMilestone process(
            GitLabMilestoneDTO dto, long serverId, @Nullable Project project, @Nullable Instant readStartedAt) {
        if (dto.iid() <= 0 || (project == null && !dto.groupMilestone())) {
            log.warn("Skipped milestone: reason=noOwnerOrNumber, serverId={}", serverId);
            return null;
        }
        String webUrl = webUrl(dto, serverId);
        Group group = groupOf(dto, serverId);
        GitLabMilestone milestone = milestones.lock(serverId, dto.nativeId()).orElse(null);

        // GitLab gives a number once, so two milestones with one number are two in time, and the later has the higher
        // id.
        GitLabMilestone sameNumber = sameNumber(dto, project, group);
        if (sameNumber != null && !sameNumber.equals(milestone)) {
            Long other = sameNumber.getNativeId();
            if (other == null && milestone == null) {
                milestone = sameNumber;
            } else if (other != null && other > dto.nativeId() && readStartedAt == null) {
                return null;
            } else {
                milestones.delete(sameNumber);
                milestones.flush();
            }
        }
        if (dto.groupMilestone() && project != null && webUrl != null) {
            GitLabMilestone copy = milestones
                    .findFirstByProject_IdAndNativeIdIsNullAndIidIsNullAndWebUrlOrderById(project.getId(), webUrl)
                    .orElse(null);
            if (copy != null && milestone == null) {
                milestone = copy;
            } else if (copy != null && milestone != null) {
                long to = milestone.getId();
                milestones.moveWork(copy.getId(), to);
                milestones.deleteById(copy.getId());
                milestones.flush();
                milestone = milestones.findById(to).orElseThrow();
            }
        }

        boolean isNew = milestone == null;
        if (milestone == null) milestone = new GitLabMilestone();
        milestone.setServerId(serverId);
        milestone.setNativeId(dto.nativeId());
        milestone.setIid(dto.iid());
        milestone.setProject(dto.groupMilestone() ? null : project);
        if (!dto.groupMilestone() || group != null) milestone.setGroup(group);

        // A late webhook would restore an older title, state or due date (sync-lifecycle.mdx). Whose milestone it is
        // has
        // no version, so a refused write still records that.
        Instant updatedAt = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(dto.updatedAt()));
        // A list with another address speaks of a moved project or group. Nothing of the stored text may stay then.
        boolean fresh = isNew || (readStartedAt != null && webUrl != null && !webUrl.equals(milestone.getWebUrl()));
        if (!fresh
                && ProviderStateVersion.refuses(
                        updatedAt,
                        milestone.getUpdatedAt(),
                        readStartedAt != null,
                        readStartedAt == null ? Instant.now() : readStartedAt,
                        milestone.getLastSyncAt())) {
            return milestones.save(milestone);
        }

        milestone.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        if (fresh || dto.description() != null) milestone.setDescription(sanitize(dto.description()));
        if (webUrl != null) milestone.setWebUrl(webUrl);
        if (fresh || dto.state() != null) milestone.setState(stateOf(dto.state()));
        if (fresh || dto.dueDate() != null) milestone.setDueOn(startOfDay(dto.dueDate()));
        if (dto.createdAt() != null) milestone.setCreatedAt(parseGitLabTimestamp(dto.createdAt()));
        if (updatedAt != null) milestone.setUpdatedAt(updatedAt);
        milestone.setLastSyncAt(Instant.now());
        return milestones.save(milestone);
    }

    /**
     * The milestone that the answer for an issue or a merge request names. One that is not stored yet is stored from
     * that answer, because the item is not read again before it changes. The next listing of the milestones completes
     * it: the row has no version yet, so each version replaces it.
     */
    @Transactional
    public @Nullable GitLabMilestone findOrCreate(@Nullable GitLabMilestoneDTO dto, Project project) {
        if (dto == null || dto.iid() <= 0) return null;
        long serverId = project.getServerId();
        String webUrl = webUrl(dto, serverId);
        Optional<GitLabMilestone> stored = milestones
                .findByServerIdAndNativeId(serverId, dto.nativeId())
                .or(() -> dto.groupMilestone() && webUrl != null
                        ? milestones.findFirstByProject_IdAndNativeIdIsNullAndIidIsNullAndWebUrlOrderById(
                                project.getId(), webUrl)
                        : Optional.empty());
        if (stored.isPresent()) return stored.get();
        Group group = groupOf(dto, serverId);
        // A webhook can store it at the same time; then its row stays.
        milestones.insertIfAbsent(
                serverId,
                dto.nativeId(),
                dto.groupMilestone() ? null : project.getId(),
                group == null ? null : group.getId(),
                new GitLabMilestoneRepository.Named(
                        dto.iid(),
                        Objects.requireNonNullElse(sanitize(dto.title()), ""),
                        stateOf(dto.state()).name().toLowerCase(Locale.ROOT),
                        webUrl),
                Instant.now());
        return milestones
                .findByServerIdAndNativeId(serverId, dto.nativeId())
                .or(() -> Optional.ofNullable(sameNumber(dto, project, group)))
                .orElse(null);
    }

    /**
     * The stored milestone with GitLab's id. A webhook for an issue or a merge request names only the id, not whether a
     * project or a group owns the milestone.
     */
    @Transactional(readOnly = true)
    public @Nullable GitLabMilestone stored(@Nullable Long nativeId, Project project) {
        if (nativeId == null) return null;
        return milestones
                .findByServerIdAndNativeId(project.getServerId(), nativeId)
                .filter(milestone -> milestone.getProject() == null
                        || project.getId().equals(milestone.getProject().getId()))
                .orElse(null);
    }

    /** Removes the milestones that a complete list of the project did not name. */
    @Transactional
    public int removeUnlisted(long projectId, Collection<Long> listedNativeIds) {
        Long[] unlisted = milestones
                .findUnlisted(projectId, listedNativeIds.toArray(Long[]::new))
                .toArray(Long[]::new);
        if (unlisted.length == 0) return 0;
        milestones.takeOffWork(projectId, unlisted);
        return milestones.deleteUnused(unlisted);
    }

    private @Nullable GitLabMilestone sameNumber(
            GitLabMilestoneDTO dto, @Nullable Project project, @Nullable Group group) {
        if (!dto.groupMilestone())
            return project == null
                    ? null
                    : milestones
                            .findByProject_IdAndIid(project.getId(), dto.iid())
                            .orElse(null);
        return group == null
                ? null
                : milestones.findByGroup_IdAndIid(group.getId(), dto.iid()).orElse(null);
    }

    private @Nullable Group groupOf(GitLabMilestoneDTO dto, long serverId) {
        String path = dto.groupPath();
        return path == null ? null : milestones.findGroup(serverId, path).orElse(null);
    }

    static GitLabMilestone.State stateOf(@Nullable String state) {
        if ("closed".equalsIgnoreCase(state)) return GitLabMilestone.State.CLOSED;
        if (state != null && !"active".equalsIgnoreCase(state))
            log.warn("Unknown GitLab milestone state, stored as active: length={}", state.length());
        return GitLabMilestone.State.ACTIVE;
    }

    /** A list names the path on the server. A webhook names the address of the project. */
    private @Nullable String webUrl(GitLabMilestoneDTO dto, long serverId) {
        if (dto.webPath() != null && !dto.webPath().isBlank()) {
            return GitLabCalls.serverUrlOf(
                            identityProviders.findById(serverId).orElseThrow().serverUrl())
                    + dto.webPath();
        }
        if (dto.projectWebUrl() != null && !dto.projectWebUrl().isBlank()) {
            return dto.projectWebUrl() + "/-/milestones/" + dto.iid();
        }
        return null;
    }

    /** GitLab sends a date. A complete timestamp is accepted too. */
    static @Nullable Instant startOfDay(@Nullable String date) {
        if (date == null || date.isBlank()) return null;
        try {
            return LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException notADate) {
            try {
                return Instant.parse(date);
            } catch (DateTimeParseException unreadable) {
                // The GitLab server writes this value with no length bound. A cut copy could split a credential so
                // that the log mask misses it, so the record gives the length only.
                log.warn("Could not parse milestone due date: length={}", date.length());
                return null;
            }
        }
    }
}
