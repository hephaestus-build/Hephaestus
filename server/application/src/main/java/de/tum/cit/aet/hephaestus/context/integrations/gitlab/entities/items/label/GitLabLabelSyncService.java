package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitLab labels via GraphQL API.
 * <p>
 * Fetches all project and inherited group labels using the
 * {@code GetProjectLabels} query with {@code includeAncestorGroups: true}.
 * <p>
 * After a complete sync, stale labels (present in DB but not on GitLab) are removed.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabLabelSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabLabelSyncService.class);
    private static final String GET_PROJECT_LABELS_DOCUMENT = "GetProjectLabels";

    private final GitLabListReader lists;
    private final GitLabLabelProcessor labelProcessor;
    private final GitLabProjectAdmission admission;

    public GitLabLabelSyncService(
            GitLabListReader lists, GitLabLabelProcessor labelProcessor, GitLabProjectAdmission admission) {
        this.lists = lists;
        this.labelProcessor = labelProcessor;
        this.admission = admission;
    }

    /**
     * Reads all labels that the work of a project can have.
     *
     * @param scopeId the workspace whose connection reads
     * @return sync result with status and count
     */
    public SyncResult syncLabels(Long scopeId, Project project) {
        return admission
                .capture(scopeId, project)
                .map(read -> syncLabels(scopeId, project, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncLabels(Long scopeId, Project project, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        var synced = new AtomicInteger();
        Set<Long> listed = new HashSet<>();
        Stop stop;
        try {
            stop = lists.eachPage(
                    scopeId,
                    new GitLabListReader.Query<>(
                            GET_PROJECT_LABELS_DOCUMENT,
                            Map.of("fullPath", projectPath),
                            "project",
                            "gid://gitlab/Project/" + read.nativeId(),
                            "labels",
                            GitLabLabelDTO::fromGraphQlNode),
                    () -> admission.renewed(read),
                    (pageRead, page) -> {
                        for (GitLabLabelDTO label : page.entries()) {
                            listed.add(label.nativeId());
                            if (labelProcessor.process(label, project, pageRead)) {
                                synced.incrementAndGet();
                            }
                        }
                    });
        } catch (ConnectionEndedException ended) {
            // The connection of the read ended or came back as a new one: this list proves no deletion.
            log.info("Stopped list: reason=connectionEnded, scopeId={}, projectPath={}", scopeId, safeProjectPath);
            return SyncResult.completed(0);
        }

        int removed = stop == null ? labelProcessor.removeUnlisted(project, listed, read) : 0;
        log.info(
                "Synced labels: scopeId={}, projectPath={}, labelCount={}, removedCount={}, stop={}",
                scopeId,
                safeProjectPath,
                synced,
                removed,
                stop);

        if (!admission.current(read)) return SyncResult.completed(0);
        return GitLabListReader.resultOf(stop, synced.get());
    }
}
