package de.tum.cit.aet.hephaestus.work.integrations.gitlab.label;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.HashSet;
import java.util.List;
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
    private final LabelRepository labelRepository;
    private final GitLabProjectAdmission admission;

    public GitLabLabelSyncService(
            GitLabListReader lists,
            GitLabLabelProcessor labelProcessor,
            LabelRepository labelRepository,
            GitLabProjectAdmission admission) {
        this.lists = lists;
        this.labelProcessor = labelProcessor;
        this.labelRepository = labelRepository;
        this.admission = admission;
    }

    /**
     * Synchronizes all labels for a repository using GraphQL.
     *
     * @param scopeId    the workspace/scope ID for authentication
     * @param repository the repository to sync labels for
     * @return sync result with status and count
     */
    public SyncResult syncLabelsForRepository(Long scopeId, Repository repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncLabelsForRepository(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncLabelsForRepository(
            Long scopeId, Repository repository, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        var context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB);
        var synced = new AtomicInteger();
        Set<String> syncedNames = new HashSet<>();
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
                            syncedNames.add(label.title());
                            if (labelProcessor.process(label, repository, context, pageRead) != null) {
                                synced.incrementAndGet();
                            }
                        }
                    });
        } catch (ConnectionEndedException ended) {
            // The connection of the read ended or came back as a new one: this list proves no deletion.
            log.info("Stopped list: reason=connectionEnded, scopeId={}, projectPath={}", scopeId, safeProjectPath);
            return SyncResult.completed(0);
        }

        int removed = stop == null ? removeStaleLabels(repository.getId(), syncedNames, context, read) : 0;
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

    private int removeStaleLabels(
            Long repositoryId,
            Set<String> syncedNames,
            ProcessingContext context,
            GitLabProjectAdmission.ProjectRead read) {
        List<Label> existingLabels = labelRepository.findAllByRepository_Id(repositoryId);
        int removedCount = 0;
        for (Label existingLabel : existingLabels) {
            if (!syncedNames.contains(existingLabel.getName())) {
                if (!labelProcessor.delete(existingLabel.getId(), context, read)) break;
                removedCount++;
                log.debug(
                        "Removed stale label: labelName={}, repoId={}",
                        sanitizeForLog(existingLabel.getName()),
                        repositoryId);
            }
        }
        return removedCount;
    }
}
