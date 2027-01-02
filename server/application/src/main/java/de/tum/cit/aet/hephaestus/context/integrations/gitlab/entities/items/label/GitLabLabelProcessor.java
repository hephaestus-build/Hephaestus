package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor.parseGitLabTimestamp;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ProjectRead;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores GitLab labels. A label of a group has one row for all projects below the group. GitLab does not say which
 * group holds it, so the row names none. An issue or a merge request names only the id and the title of a label: until
 * a list of the labels says more, the row belongs to the project of that work.
 */
@Service
@RequiredArgsConstructor
public class GitLabLabelProcessor {
    private final GitLabLabelRepository labels;
    private final GitLabProjectAdmission admission;

    /** Stores one label from a list of the project's labels. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean process(GitLabLabelDTO listed, Project project, ProjectRead read) {
        if (!admission.hold(read)) return false;
        long serverId = project.getServerId();
        GitLabLabel label =
                labels.findByServerIdAndNativeId(serverId, listed.nativeId()).orElseGet(GitLabLabel::new);
        GitLabLabel named =
                labels.findByProject_IdAndName(project.getId(), listed.title()).orElse(null);
        if (named != null && !named.getId().equals(label.getId())) {
            if (label.getId() == null && !listed.ofGroup()) {
                // The row has no id of GitLab yet, or GitLab deleted its label and made a new one with the title.
                label = named;
            } else {
                label = replace(named, label, serverId, listed);
            }
        }
        label.setServerId(serverId);
        label.setNativeId(listed.nativeId());
        label.setProject(listed.ofGroup() ? null : project);
        label.setName(listed.title());
        if (listed.color() != null) label.setColor(listed.color());
        label.setDescription(listed.description());
        if (listed.createdAt() != null) label.setCreatedAt(parseGitLabTimestamp(listed.createdAt()));
        if (listed.updatedAt() != null) label.setUpdatedAt(parseGitLabTimestamp(listed.updatedAt()));
        label.setLastSyncAt(Instant.now());
        labels.save(label);
        return true;
    }

    /** The project's row holds the title of another label. Its work goes to that label, and the row goes. */
    private GitLabLabel replace(GitLabLabel named, GitLabLabel label, long serverId, GitLabLabelDTO listed) {
        long from = named.getId();
        GitLabLabel to = label;
        if (to.getId() == null) {
            to.setServerId(serverId);
            to.setNativeId(listed.nativeId());
            to.setName(listed.title());
            to = labels.saveAndFlush(to);
        }
        long id = to.getId();
        labels.copyWork(from, id);
        labels.deleteById(from);
        labels.flush();
        return labels.findById(id).orElseThrow();
    }

    /** Removes the labels that a complete list of the project did not name. */
    @Transactional
    public int removeUnlisted(Project project, Collection<Long> listedNativeIds, ProjectRead read) {
        if (!admission.hold(read)) return 0;
        Long[] unlisted = labels.findUnlisted(project.getId(), listedNativeIds.toArray(Long[]::new))
                .toArray(Long[]::new);
        if (unlisted.length == 0) return 0;
        labels.takeOffWork(project.getId(), unlisted);
        return labels.deleteUnused(project.getId(), unlisted);
    }

    /**
     * Replaces the labels of an issue or a merge request with those that GitLab names.
     *
     * @param named the whole list, or null when it is unknown. The stored labels then stay.
     * @return whether the stored labels changed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replace(Set<GitLabLabel> current, @Nullable List<SyncLabelData> named, Project project) {
        if (named == null) return false;
        var wanted = new LinkedHashMap<Long, GitLabLabel>();
        for (SyncLabelData label : named) {
            GitLabLabel stored = named(label.nativeId(), label.title(), label.color(), project);
            if (stored != null) wanted.put(stored.getId(), stored);
        }
        if (current.stream().map(GitLabLabel::getId).collect(Collectors.toSet()).equals(wanted.keySet())) return false;
        current.clear();
        current.addAll(wanted.values());
        return true;
    }

    /** The label that an issue or a merge request of the project names. */
    private @Nullable GitLabLabel named(
            @Nullable Long nativeId, @Nullable String title, @Nullable String color, Project project) {
        if (title == null || title.isBlank()) return null;
        Optional<GitLabLabel> stored = find(nativeId, title, project);
        if (stored.isPresent()) return stored.get();
        labels.insertIfAbsent(project.getServerId(), nativeId, project.getId(), title, color);
        return find(nativeId, title, project).orElse(null);
    }

    private Optional<GitLabLabel> find(@Nullable Long nativeId, String title, Project project) {
        return Optional.ofNullable(nativeId)
                .flatMap(id -> labels.findByServerIdAndNativeId(project.getServerId(), id))
                .or(() -> labels.findByProject_IdAndName(project.getId(), title));
    }
}
