package de.tum.cit.aet.hephaestus.work.integrations.gitlab.label;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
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

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabLabelProcessor labelProcessor;
    private final LabelRepository labelRepository;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;

    public GitLabLabelSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabLabelProcessor labelProcessor,
            LabelRepository labelRepository,
            GitLabSyncProperties gitLabProperties,
            GitLabProjectAdmission admission) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.labelProcessor = labelProcessor;
        this.labelRepository = labelRepository;
        this.gitLabProperties = gitLabProperties;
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

        log.info("Starting label sync: scopeId={}, projectPath={}", scopeId, safeProjectPath);

        int totalSynced = 0;
        Set<String> syncedNames = new HashSet<>();
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        boolean rateLimitAborted = false;
        boolean errorAborted = false;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Reached max pagination pages: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    break;
                }

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Label sync interrupted: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    rateLimitAborted = true;
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(GitLabSyncConstants.LARGE_PAGE_SIZE, remaining);

                var pageRead = admission.renewed(read);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_PROJECT_LABELS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("first", pageSize)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "labels for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    errorAborted = true;
                    break;
                }
                if (!responseHandler.isWholePageOf(
                        Objects.requireNonNull(response), read.nativeId(), "project.labels")) {
                    log.warn(
                            "Stopped label sync: reason=pageNotWhole, scopeId={}, projectPath={}",
                            scopeId,
                            safeProjectPath);
                    errorAborted = true;
                    break;
                }

                @SuppressWarnings({"unchecked", "rawtypes"})
                List<Map<String, Object>> nodes = (List) Objects.requireNonNull(response)
                        .field("project.labels.nodes")
                        .toEntityList(Map.class);

                if (nodes == null || nodes.isEmpty()) {
                    break;
                }

                ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB);
                for (Map<String, Object> node : nodes) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typedNode = node;
                    GitLabLabelDTO dto = GitLabLabelDTO.fromGraphQlNode(typedNode);
                    if (dto != null) {
                        syncedNames.add(dto.title());
                        Label label = labelProcessor.process(dto, repository, context, pageRead);
                        if (label != null) {
                            totalSynced++;
                        }
                    }
                }

                GitLabPageInfo pageInfo = Objects.requireNonNull(response)
                        .field("project.labels.pageInfo")
                        .toEntity(GitLabPageInfo.class);
                cursor = pageInfo != null ? pageInfo.endCursor() : null;
                page++;

                if (pageInfo == null || !pageInfo.hasNextPage()) {
                    break;
                }
                if (responseHandler.isPaginationLoop(cursor, previousCursor, "labels for " + safeProjectPath, log)) {
                    errorAborted = true;
                    break;
                }
                previousCursor = cursor;
            } while (true);
        } catch (ProviderReply.ThrottleException throttle) {
            rateLimitAborted = true;
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Error during label sync: scopeId={}, projectPath={}", scopeId, safeProjectPath, e);
            errorAborted = true;
        }

        boolean syncComplete = !rateLimitAborted && !errorAborted && page < GitLabSyncConstants.MAX_PAGINATION_PAGES;

        // Remove stale labels only if sync completed fully
        if (syncComplete) {
            int removedCount = removeStaleLabels(
                    repository.getId(),
                    syncedNames,
                    ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB),
                    read);
            if (removedCount > 0) {
                log.info("Removed stale labels: removedCount={}, projectPath={}", removedCount, safeProjectPath);
            }
        } else {
            log.warn(
                    "Skipped stale label removal: reason=incompleteSync, projectPath={}, pagesProcessed={}",
                    safeProjectPath,
                    page);
        }

        log.info(
                "Completed label sync: projectPath={}, labelCount={}, complete={}, scopeId={}",
                safeProjectPath,
                totalSynced,
                syncComplete,
                scopeId);

        if (!admission.current(read)) return SyncResult.completed(0);
        if (rateLimitAborted) {
            return SyncResult.abortedRateLimit(totalSynced);
        }
        if (errorAborted) {
            return SyncResult.abortedError(totalSynced);
        }
        return SyncResult.completed(totalSynced);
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
