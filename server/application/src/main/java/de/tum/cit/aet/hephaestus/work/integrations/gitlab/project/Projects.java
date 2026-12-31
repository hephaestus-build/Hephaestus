package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Groups;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectObservationStore.Result;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores the projects that GitLab reports, each one after the group that holds it. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class Projects {

    private static final Logger log = LoggerFactory.getLogger(Projects.class);

    /** For the store only: whether the project lies in the namespace of a person. */
    static final String OWNED_BY_PERSON = "owned_by_person";

    private final ProjectObservationStore observations;
    private final Groups groups;

    /**
     * Stores the answer of GitLab about one project. A project without a group belongs to a person.
     *
     * @param read the snapshot taken before GitLab was asked
     * @return null when the answer cannot be stored: it misses a field, or it names another project than the read
     */
    @Transactional
    public @Nullable Result store(@Nullable GitLabProjectResponse project, long providerId, ReadersRead read) {
        var holder = new HashMap<String, @Nullable Object>();
        if (project != null && project.group() == null) {
            holder.put("group_id", null);
            holder.put(OWNED_BY_PERSON, true);
        }
        return store(project, providerId, holder, read);
    }

    /**
     * Stores a project of a list of a group. GitLab can leave the group of a project out of a list, which proves no move
     * and no owner.
     *
     * @param directlyIn the group whose own projects were listed, or null for a list that also holds those below it
     * @return as {@link #store}
     */
    @Transactional
    public @Nullable Result storeListed(
            @Nullable GitLabProjectResponse project, long providerId, @Nullable Long directlyIn, ReadersRead read) {
        var holder = new HashMap<String, @Nullable Object>();
        if (directlyIn != null) {
            holder.put("group_id", directlyIn);
            holder.put(OWNED_BY_PERSON, false);
        }
        return store(project, providerId, holder, read);
    }

    private @Nullable Result store(
            @Nullable GitLabProjectResponse project,
            long providerId,
            Map<String, @Nullable Object> holder,
            ReadersRead read) {
        if (project == null || project.id() == null || project.fullPath() == null || project.webUrl() == null) {
            log.warn("Skipped project: reason=nullOrMissingFields");
            return null;
        }
        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractEntityId(project.id());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped project: reason=invalidGlobalId, gid={}", sanitizeForLog(project.id()));
            return null;
        }
        if (nativeId != read.repositoryNativeId() || providerId != read.providerId()) return null;

        var patch = ProjectObservationStore.path(
                project.fullPath(), Objects.requireNonNullElse(project.name(), project.fullPath()), project.webUrl());
        patch.putAll(holder);
        if (project.group() != null) {
            var group = Groups.Seen.of(project.group());
            if (group == null) {
                log.warn("Skipped project: reason=unreadableGroup, projectPath={}", sanitizeForLog(project.fullPath()));
                return null;
            }
            patch.put("group_id", groups.store(providerId, group).getId());
            patch.put(OWNED_BY_PERSON, false);
        }
        patch.put("description", project.description());
        patch.put("archived", Boolean.TRUE.equals(project.archived()));
        var branch = project.repository() == null ? null : project.repository().rootRef();
        patch.put("default_branch", Objects.requireNonNullElse(branch, "main"));
        var created = timestamp(project.createdAt());
        if (created != null) patch.put("created_at", created.toString());
        var latest = timestamp(project.lastActivityAt());
        if (latest != null) patch.put("updated_at", latest.toString());
        return observations.observe(read, Observation.read(read, visibility(project.visibility()), patch));
    }

    private static ProjectVisibility visibility(@Nullable String reported) {
        return switch (reported == null ? "" : reported.toLowerCase(Locale.ROOT)) {
            case "public" -> ProjectVisibility.PUBLIC;
            case "private" -> ProjectVisibility.PRIVATE;
            case "internal" -> ProjectVisibility.INTERNAL;
            default -> ProjectVisibility.UNKNOWN;
        };
    }

    private static @Nullable Instant timestamp(@Nullable String reported) {
        if (reported == null || reported.isBlank()) return null;
        try {
            return OffsetDateTime.parse(reported).toInstant();
        } catch (DateTimeParseException e) {
            log.warn("Could not parse timestamp: value={}", sanitizeForLog(reported));
            return null;
        }
    }
}
