package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.GROUP_PROJECTS_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.extractEntityId;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Projects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Service for syncing GitLab groups and their projects via GraphQL API.
 * <p>
 * This service:
 * <ul>
 *   <li>Fetches all projects in a group via paginated {@code GetGroupProjects} query</li>
 *   <li>Stores each project through {@link Projects}</li>
 * </ul>
 * <p>
 * Rate limit awareness is handled by checking the rate limit tracker between pagination
 * pages and adjusting page size when the budget is low.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGroupSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabGroupSyncService.class);

    private static final String GET_GROUP_PROJECTS_DOCUMENT = "GetGroupProjects";

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final Groups groups;
    private final Projects projects;
    private final GitLabSyncProperties gitLabProperties;
    private final IdentityProviderLookup identityProviders;
    private final GitLabProjectAdmission admission;
    private final GitLabOrganizationLinkService organizationLinkService;

    public GitLabGroupSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            Groups groups,
            Projects projects,
            GitLabSyncProperties gitLabProperties,
            IdentityProviderLookup identityProviders,
            GitLabProjectAdmission admission,
            GitLabOrganizationLinkService organizationLinkService) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.groups = groups;
        this.projects = projects;
        this.gitLabProperties = gitLabProperties;
        this.identityProviders = identityProviders;
        this.admission = admission;
        this.organizationLinkService = organizationLinkService;
    }

    /**
     * Syncs all projects in a GitLab group (including subgroups) using cursor-based pagination.
     * <p>
     * Each project is stored after the group that holds it, which can be a subgroup.
     * <p>
     * Rate limits are tracked between pages and page size adapts to remaining budget.
     * Individual project failures do not abort the sync — they are counted in the result.
     *
     * @param scopeId       the workspace/scope ID for authentication
     * @param groupFullPath the full path of the group
     * @param serverUrl     workspace's GitLab base URL; null or blank aborts the sync
     * @return structured result with the stored projects, page counts, and error counts
     */
    // Note: intentionally NOT @Transactional — this is an orchestrator that makes multiple
    // API calls with throttle delays between pages. Each project upsert and the group sync
    // have their own @Transactional boundaries, so we don't hold a DB connection during
    // network calls or Thread.sleep().
    public GitLabSyncResult syncGroupProjects(
            Long scopeId, @Nullable String groupFullPath, @Nullable String serverUrl) {
        if (groupFullPath == null || groupFullPath.isBlank()) {
            log.warn("Skipped group projects sync: reason=nullOrBlankGroupPath, scopeId={}", scopeId);
            return GitLabSyncResult.aborted(GitLabSyncResult.Status.ABORTED_ERROR, Collections.emptyList(), 0, 0);
        }
        if (serverUrl == null || serverUrl.isBlank()) {
            log.warn("Skipped group projects sync: reason=nullOrBlankServerUrl, scopeId={}", scopeId);
            return GitLabSyncResult.aborted(GitLabSyncResult.Status.ABORTED_ERROR, Collections.emptyList(), 0, 0);
        }
        String safeGroupPath = sanitizeForLog(groupFullPath);

        // The first page also names the group itself.
        Long rootGroupId = null;

        var syncedProjects = new LinkedHashMap<Long, Project>();
        String cursor = null;
        String previousCursor = null;
        int pageCount = 0;
        int projectsSkipped = 0;
        int projectsRedacted = 0;
        boolean hadApiFailure = false;
        int reportedTotalCount = -1;
        Set<Long> listedNativeIds = new HashSet<>();

        try {
            long serverId = identityProviders
                    .findId(IdentityProviderType.GITLAB, serverUrl)
                    .orElseThrow(() -> new IllegalStateException(
                            "IdentityProvider not found for type=GITLAB, serverUrl=" + serverUrl));
            var read = admission.captureConnection(scopeId, serverId).orElse(null);
            Long groupId = organizationLinkService.connectedGroupId(scopeId).orElse(null);
            if (read == null || groupId == null) {
                return GitLabSyncResult.aborted(GitLabSyncResult.Status.ABORTED_ERROR, List.of(), 0, 0);
            }

            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            do {
                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Interrupted while waiting for rate limit reset: scopeId={}", scopeId);
                    return GitLabSyncResult.aborted(
                            GitLabSyncResult.Status.ABORTED_RATE_LIMIT,
                            List.copyOf(syncedProjects.values()),
                            pageCount,
                            projectsSkipped);
                }

                int pageSize =
                        adaptPageSize(GROUP_PROJECTS_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId));
                var metadata = admission.beginRepositoryReads(read);
                var pageRead = admission.renewed(read);
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_GROUP_PROJECTS_DOCUMENT)
                        .variable("fullPath", groupFullPath)
                        .variable("first", pageSize)
                        .variable("after", cursor)
                        .variable("includeSubgroups", true));

                var handleResult = responseHandler.handle(response, "group projects for " + safeGroupPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    hadApiFailure = true;
                    break;
                }
                if (!GitLabGraphQlResponseHandler.isGroup(Objects.requireNonNull(response), groupId)) {
                    log.warn("Stopped project listing: reason=notTheConnectedGroup, groupPath={}", safeGroupPath);
                    hadApiFailure = true;
                    break;
                }

                // On the first page, extract and persist the top-level group from inlined fields
                if (pageCount == 0) {
                    // Extract reported total count for post-sync verification
                    try {
                        Object countField = Objects.requireNonNull(response)
                                .field("group.projects.count")
                                .getValue();
                        if (countField instanceof Number number) {
                            reportedTotalCount = number.intValue();
                            log.info(
                                    "Project connection reports count={}, groupPath={}",
                                    reportedTotalCount,
                                    safeGroupPath);
                        }
                    } catch (Exception e) {
                        log.debug("Could not extract project count: groupPath={}", safeGroupPath);
                    }

                    GitLabGroupResponse groupData =
                            Objects.requireNonNull(response).field("group").toEntity(GitLabGroupResponse.class);
                    var seen = Groups.Seen.of(groupData);
                    if (seen != null) {
                        rootGroupId = admission
                                .writeGroup(
                                        pageRead,
                                        () -> groups.store(pageRead.connectionId(), serverId, seen)
                                                .getId())
                                .orElse(null);
                    }
                    if (rootGroupId == null) {
                        log.warn(
                                "Failed to resolve group on first page, aborting sync: scopeId={}, groupPath={}",
                                scopeId,
                                safeGroupPath);
                        hadApiFailure = true;
                        break;
                    }
                    log.info("Synced group: scopeId={}, groupId={}, groupPath={}", scopeId, rootGroupId, safeGroupPath);
                }

                // Parse project nodes — each project may belong to a different subgroup
                List<GitLabProjectResponse> listed = Objects.requireNonNull(response)
                        .field("group.projects.nodes")
                        .toEntityList(GitLabProjectResponse.class);

                for (GitLabProjectResponse project : listed) {
                    if (project == null) {
                        projectsRedacted++;
                        continue;
                    }
                    try {
                        long nativeId = extractEntityId(project.id());
                        listedNativeIds.add(nativeId);
                        var applied = admission.discover(
                                pageRead,
                                nativeId,
                                Objects.requireNonNull(project.fullPath()),
                                serverUrl,
                                () -> Optional.ofNullable(projects.storeListed(
                                        project, serverId, null, metadata.forRepository(nativeId))));
                        if (applied.isPresent()) {
                            if (applied.get().isPresent()) {
                                var stored = applied.get().get();
                                if (stored.applied() && stored.project() != null) {
                                    syncedProjects.put(nativeId, stored.project());
                                }
                            } else {
                                projectsSkipped++;
                            }
                        }
                    } catch (SyncRunLostException lost) {
                        throw lost;
                    } catch (Exception e) {
                        projectsSkipped++;
                        log.warn(
                                "Failed to process project: fullPath={}, error={}",
                                sanitizeForLog(project.fullPath()),
                                e.getClass().getSimpleName());
                    }
                }

                // Check pagination
                GitLabPageInfo pageInfo = Objects.requireNonNull(response)
                        .field("group.projects.pageInfo")
                        .toEntity(GitLabPageInfo.class);

                // Only an explicit last page proves the listing complete.
                if (pageInfo == null) {
                    log.warn("Pagination info missing: groupPath={}, page={}", safeGroupPath, pageCount);
                    hadApiFailure = true;
                    break;
                }
                if (!pageInfo.hasNextPage()) {
                    break;
                }

                cursor = pageInfo.endCursor();
                if (cursor == null) {
                    log.warn(
                            "Pagination cursor is null despite hasNextPage=true: groupPath={}, page={}",
                            safeGroupPath,
                            pageCount);
                    hadApiFailure = true;
                    break;
                }
                if (responseHandler.isPaginationLoop(
                        cursor, previousCursor, "group projects for " + safeGroupPath, log)) {
                    hadApiFailure = true;
                    break;
                }
                previousCursor = cursor;
                pageCount++;

                // Throttle between pages to respect rate limits
                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            } while (pageCount < MAX_PAGINATION_PAGES);

            int totalPages = pageCount + 1;

            // Null nodes typically indicate GitLab server-side timeouts when resolving
            // complex nested fields (e.g., group{} sub-objects per project node).
            // This causes data loss — the affected projects are silently dropped.
            if (projectsRedacted > 0) {
                log.warn(
                        "GraphQL returned {} null project node(s) (likely server-side timeout): groupPath={}, "
                                + "synced={}, nullNodes={}, reportedCount={}. "
                                + "Consider reducing GROUP_PROJECTS_PAGE_SIZE.",
                        projectsRedacted,
                        safeGroupPath,
                        syncedProjects.size(),
                        projectsRedacted,
                        reportedTotalCount);
            }

            // Warn if pagination was truncated (more pages exist but we hit the safety limit)
            if (pageCount >= MAX_PAGINATION_PAGES) {
                log.warn(
                        "Pagination truncated at {} pages for group: scopeId={}, groupPath={}, syncedSoFar={}",
                        MAX_PAGINATION_PAGES,
                        scopeId,
                        safeGroupPath,
                        syncedProjects.size());
                return GitLabSyncResult.aborted(
                        GitLabSyncResult.Status.ABORTED_ERROR,
                        List.copyOf(syncedProjects.values()),
                        totalPages,
                        projectsSkipped);
            }

            int projectsReconciled = 0;
            boolean directProjectsListed = true;
            if (!hadApiFailure && rootGroupId != null) {
                int recursivelySynced = syncedProjects.size();
                directProjectsListed = reconcileDirectProjects(
                        scopeId, groupFullPath, groupId, rootGroupId, serverUrl, read, syncedProjects, listedNativeIds);
                projectsReconciled = syncedProjects.size() - recursivelySynced;
            }

            // Fewer projects than GitLab counted means some were never listed: the result is incomplete.
            boolean projectsMissing = listedNativeIds.size() + projectsRedacted < reportedTotalCount;
            if (projectsMissing) {
                log.warn(
                        "Project connection overflow detected: groupPath={}, synced={}, skipped={}, redacted={}, "
                                + "reportedCount={}. Some projects were not fetched.",
                        safeGroupPath,
                        syncedProjects.size(),
                        projectsSkipped,
                        projectsRedacted,
                        reportedTotalCount);
            }

            log.info(
                    "Synced group projects: scopeId={}, groupPath={}, synced={}, failed={}, redacted={}, "
                            + "reconciled={}, pages={}",
                    scopeId,
                    safeGroupPath,
                    syncedProjects.size(),
                    projectsSkipped,
                    projectsRedacted,
                    projectsReconciled,
                    totalPages);

            var synced = List.copyOf(syncedProjects.values());
            // API failure during pagination → report as aborted, not completed
            if (hadApiFailure) {
                return GitLabSyncResult.aborted(
                        GitLabSyncResult.Status.ABORTED_ERROR, synced, totalPages, projectsSkipped);
            }
            // Processing failures, redacted (null) projects and unlisted projects all mean an incomplete sync
            if (projectsSkipped > 0 || projectsRedacted > 0 || projectsMissing || !directProjectsListed) {
                return GitLabSyncResult.withErrors(
                        synced, totalPages, projectsSkipped, projectsRedacted, projectsReconciled);
            }
            return GitLabSyncResult.completed(synced, totalPages, projectsRedacted, projectsReconciled);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted during group project sync: scopeId={}, groupPath={}", scopeId, safeGroupPath);
            return GitLabSyncResult.aborted(
                    GitLabSyncResult.Status.ABORTED_ERROR,
                    List.copyOf(syncedProjects.values()),
                    pageCount,
                    projectsSkipped);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error(
                    "Failed to sync group projects: scopeId={}, groupPath={}, syncedSoFar={}",
                    scopeId,
                    safeGroupPath,
                    syncedProjects.size(),
                    e);
            return GitLabSyncResult.aborted(
                    GitLabSyncResult.Status.ABORTED_ERROR,
                    List.copyOf(syncedProjects.values()),
                    pageCount,
                    projectsSkipped);
        }
    }

    /**
     * Fetches direct projects because {@code includeSubgroups: true} can silently drop them.
     * Each observation reaches the metadata writer with the snapshot taken for its page.
     *
     * @return whether every direct project was listed and processed; the projects recovered before
     *     an incomplete pass stay in {@code syncedProjects}
     */
    private boolean reconcileDirectProjects(
            Long scopeId,
            String groupFullPath,
            long groupId,
            Long rootGroupId,
            String serverUrl,
            GitLabProjectAdmission.ConnectionRead read,
            Map<Long, Project> syncedProjects,
            Set<Long> listedNativeIds) {
        String safeGroupPath = sanitizeForLog(groupFullPath);
        boolean listedToEnd = false;
        boolean projectMissed = false;

        try {
            String reconCursor = null;
            String previousReconCursor = null;
            int reconPageCount = 0;

            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            do {
                // This waits up to 70s for rate limit reset (GitLab resets every 60s) instead
                // of skipping reconciliation — consistent with all other GitLab sync services.
                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Interrupted during reconciliation rate limit wait: groupPath={}", safeGroupPath);
                    break;
                }

                int pageSize =
                        adaptPageSize(GROUP_PROJECTS_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId));
                var metadata = admission.beginRepositoryReads(read);
                var pageRead = admission.renewed(read);
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_GROUP_PROJECTS_DOCUMENT)
                        .variable("fullPath", groupFullPath)
                        .variable("first", pageSize)
                        .variable("after", reconCursor)
                        .variable("includeSubgroups", false));

                var handleResult = responseHandler.handle(response, "reconciliation for " + safeGroupPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }
                if (!GitLabGraphQlResponseHandler.isGroup(Objects.requireNonNull(response), groupId)) {
                    log.warn("Stopped reconciliation: reason=notTheConnectedGroup, groupPath={}", safeGroupPath);
                    break;
                }

                List<GitLabProjectResponse> listed = Objects.requireNonNull(response)
                        .field("group.projects.nodes")
                        .toEntityList(GitLabProjectResponse.class);

                for (GitLabProjectResponse project : listed) {
                    if (project == null || project.id() == null) {
                        projectMissed = true;
                        continue;
                    }
                    try {
                        long nativeId = extractEntityId(project.id());
                        listedNativeIds.add(nativeId);
                        var applied = admission.discover(
                                pageRead,
                                nativeId,
                                Objects.requireNonNull(project.fullPath()),
                                serverUrl,
                                () -> Optional.ofNullable(projects.storeListed(
                                        project, read.serverId(), rootGroupId, metadata.forRepository(nativeId))));
                        if (applied.isPresent()) {
                            if (applied.get().isPresent()) {
                                var stored = applied.get().get();
                                if (stored.applied() && stored.project() != null) {
                                    syncedProjects.put(nativeId, stored.project());
                                }
                            } else {
                                projectMissed = true;
                            }
                        }
                    } catch (SyncRunLostException lost) {
                        throw lost;
                    } catch (Exception e) {
                        projectMissed = true;
                        log.warn(
                                "Failed to reconcile project: fullPath={}, error={}",
                                sanitizeForLog(project.fullPath()),
                                e.getClass().getSimpleName());
                    }
                }

                GitLabPageInfo pageInfo = Objects.requireNonNull(response)
                        .field("group.projects.pageInfo")
                        .toEntity(GitLabPageInfo.class);

                // Only an explicit last page proves every direct project was listed.
                if (pageInfo == null) {
                    log.warn(
                            "Reconciliation pagination info missing: groupPath={}, page={}",
                            safeGroupPath,
                            reconPageCount);
                    break;
                }
                if (!pageInfo.hasNextPage()) {
                    listedToEnd = true;
                    break;
                }

                reconCursor = pageInfo.endCursor();
                if (reconCursor == null) {
                    log.warn(
                            "Reconciliation cursor null despite hasNextPage=true: groupPath={}, page={}",
                            safeGroupPath,
                            reconPageCount);
                    break;
                }
                if (responseHandler.isPaginationLoop(
                        reconCursor, previousReconCursor, "reconciliation for " + safeGroupPath, log)) {
                    break;
                }
                previousReconCursor = reconCursor;
                reconPageCount++;

                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            } while (reconPageCount < MAX_PAGINATION_PAGES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted during reconciliation: groupPath={}", safeGroupPath);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.warn("Reconciliation failed (primary sync results preserved): groupPath={}", safeGroupPath, e);
        }

        return listedToEnd && !projectMissed;
    }
}
