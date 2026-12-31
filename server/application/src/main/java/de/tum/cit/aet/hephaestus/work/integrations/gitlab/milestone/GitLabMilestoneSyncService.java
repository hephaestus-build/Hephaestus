package de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ListRead;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitLab milestones via GraphQL API.
 * <p>
 * Two entry points:
 * <ul>
 *     <li>{@link #syncMilestonesForRepository(Long, Repository)} — fetches project-level milestones
 *         using {@code project.milestones(includeAncestors: true)}. Group milestones that happen
 *         to surface through this query are stored with a deterministic negative
 *         {@code nativeId} to avoid {@code (provider_id, native_id)} collisions across projects.</li>
 *     <li>{@link #syncMilestonesForGroup(Long, String, List)} — fetches group-level milestones
 *         (including descendant subgroups) and attaches each discovered milestone to every
 *         repository in the group. Closes a gap where GitLab's {@code project.milestones}
 *         field does not reliably surface group milestones in all instance configurations.</li>
 * </ul>
 * After a complete sync, stale milestones (present in DB but not on GitLab) are removed.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMilestoneSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneSyncService.class);
    private static final String GET_PROJECT_MILESTONES_DOCUMENT = "GetProjectMilestones";
    private static final String GET_GROUP_MILESTONES_DOCUMENT = "GetGroupMilestones";

    private final GitLabListReader lists;
    private final GitLabMilestoneProcessor milestoneProcessor;
    private final MilestoneRepository milestoneRepository;
    private final GitLabProjectAdmission admission;
    private final GitLabOrganizationLinkService organizationLinkService;

    public GitLabMilestoneSyncService(
            GitLabListReader lists,
            GitLabMilestoneProcessor milestoneProcessor,
            MilestoneRepository milestoneRepository,
            GitLabProjectAdmission admission,
            GitLabOrganizationLinkService organizationLinkService) {
        this.lists = lists;
        this.milestoneProcessor = milestoneProcessor;
        this.milestoneRepository = milestoneRepository;
        this.admission = admission;
        this.organizationLinkService = organizationLinkService;
    }

    /**
     * Synchronizes all milestones for a repository using GraphQL.
     *
     * @param scopeId    the workspace/scope ID for authentication
     * @param repository the repository to sync milestones for
     * @return sync result with status and count
     */
    public SyncResult syncMilestonesForRepository(Long scopeId, Repository repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncMilestonesForRepository(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncMilestonesForRepository(
            Long scopeId, Repository repository, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        var context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB);
        var synced = new AtomicInteger();
        Set<Integer> syncedNumbers = new HashSet<>();
        Stop stop;
        try {
            stop = lists.eachPage(
                    scopeId,
                    new GitLabListReader.Query<>(
                            GET_PROJECT_MILESTONES_DOCUMENT,
                            Map.of("fullPath", projectPath),
                            "project",
                            "gid://gitlab/Project/" + read.nativeId(),
                            "milestones",
                            GitLabMilestoneDTO::fromGraphQlNode),
                    () -> new PageStart(admission.renewed(read), Instant.now()),
                    (start, page) -> {
                        var pageContext = context.withObservedAt(start.at());
                        for (GitLabMilestoneDTO milestone : page.entries()) {
                            syncedNumbers.add(milestone.storedNumber());
                            if (admission
                                    .write(
                                            start.read(),
                                            () -> milestoneProcessor.process(milestone, repository, pageContext))
                                    .isPresent()) {
                                synced.incrementAndGet();
                            }
                        }
                    });
        } catch (ConnectionEndedException ended) {
            // The connection of the read ended or came back as a new one: this list proves no deletion.
            log.info("Stopped list: reason=connectionEnded, scopeId={}, projectPath={}", scopeId, safeProjectPath);
            return SyncResult.completed(0);
        }

        int removed = stop == null
                ? admission
                        .write(read, () -> removeStaleMilestones(repository.getId(), syncedNumbers, context))
                        .orElse(0)
                : 0;
        log.info(
                "Synced milestones: scopeId={}, projectPath={}, milestoneCount={}, removedCount={}, stop={}",
                scopeId,
                safeProjectPath,
                synced,
                removed,
                stop);
        return GitLabListReader.resultOf(stop, synced.get());
    }

    /** The processor lets a read begun after a milestone's last write settle an equal version. */
    private record PageStart(GitLabProjectAdmission.ProjectRead read, Instant at) {}

    /**
     * Synchronizes group milestones (including ancestors and descendant subgroups) and attaches
     * every discovered milestone to each repository in {@code repositoriesInGroup}.
     * <p>
     * <b>Scoping tradeoff (pattern b):</b> GitLab group milestones span all projects in a group,
     * but the {@code milestone} table is rooted at {@code repository_id} for per-repository
     * reads. We therefore fan out each group milestone to every repo in the group.
     * Each fan-out row uses a deterministic negative {@code nativeId} keyed on
     * the repository and the milestone's GitLab id (see {@link GitLabMilestoneProcessor#process}), which avoids
     * {@code (provider_id, native_id)} collisions without introducing a new schema column.
     * Pagination continues until {@code hasNextPage=false} or the response list is empty.
     *
     * @param scopeId              workspace/scope ID for authentication
     * @param groupFullPath        the top-level group path (e.g. {@code "training.fixture.invalid/program/run0001"})
     * @param repositoriesInGroup  repositories that should receive the milestone fan-out
     * @return sync result with total number of milestone rows written (milestones * repos)
     */
    public SyncResult syncMilestonesForGroup(Long scopeId, String groupFullPath, List<Repository> repositoriesInGroup) {
        var reads = new HashMap<Long, GitLabProjectAdmission.ProjectRead>();
        var providers = admission.providersFor(
                repositoriesInGroup.stream().map(Repository::getProviderId).collect(Collectors.toSet()));
        for (Repository repository : repositoriesInGroup) {
            admission.capture(scopeId, repository, providers).ifPresent(read -> reads.put(repository.getId(), read));
        }
        return syncMilestonesForGroup(scopeId, groupFullPath, repositoriesInGroup, reads);
    }

    public SyncResult syncMilestonesForGroup(
            Long scopeId,
            String groupFullPath,
            List<Repository> repositoriesInGroup,
            Map<Long, GitLabProjectAdmission.ProjectRead> reads) {
        String safeGroupPath = sanitizeForLog(groupFullPath);

        if (groupFullPath == null || groupFullPath.isBlank()) {
            log.debug("Skipping group milestone sync: reason=blankGroupPath, scopeId={}", scopeId);
            return SyncResult.completed(0);
        }
        if (repositoriesInGroup == null || repositoriesInGroup.isEmpty()) {
            log.debug("Skipping group milestone sync: reason=noRepos, scopeId={}, group={}", scopeId, safeGroupPath);
            return SyncResult.completed(0);
        }

        log.info(
                "Starting group milestone sync: scopeId={}, group={}, repoCount={}",
                scopeId,
                safeGroupPath,
                repositoriesInGroup.size());

        Long groupId = organizationLinkService.connectedGroupId(scopeId).orElse(null);
        if (groupId == null) {
            log.debug("Skipping group milestone sync: reason=noConnectedGroup, scopeId={}", scopeId);
            return SyncResult.completed(0);
        }

        // The processor lets a read begun after a milestone's last write settle an equal version.
        Instant readStartedAt = Instant.now();
        ListRead<GitLabMilestoneDTO> listed = lists.read(
                scopeId,
                new GitLabListReader.Query<>(
                        GET_GROUP_MILESTONES_DOCUMENT,
                        Map.of("fullPath", groupFullPath, "includeAncestors", true, "includeDescendants", true),
                        "group",
                        "gid://gitlab/Group/" + groupId,
                        "milestones",
                        GitLabMilestoneDTO::fromGraphQlNode));
        // Nothing is removed here, so the milestones of an incomplete list are stored too.
        List<GitLabMilestoneDTO> found;
        @Nullable Stop stop;
        switch (listed) {
            case ListRead.Whole<GitLabMilestoneDTO>(var items) -> {
                found = items;
                stop = null;
            }
            case ListRead.Incomplete<GitLabMilestoneDTO>(var items, var reason) -> {
                found = items;
                stop = reason;
            }
        }
        // The descendants of a group include its projects. A project's milestone belongs to that project alone, and the
        // project's own sync reads it.
        List<GitLabMilestoneDTO> collected =
                found.stream().filter(GitLabMilestoneDTO::groupMilestone).toList();

        int totalWritten = 0;
        if (!collected.isEmpty()) {
            for (Repository repo : repositoriesInGroup) {
                GitLabProjectAdmission.ProjectRead read = reads.get(repo.getId());
                if (read == null) continue;
                ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITLAB)
                        .withObservedAt(readStartedAt);
                for (GitLabMilestoneDTO dto : collected) {
                    try {
                        Milestone saved = admission
                                .write(read, () -> milestoneProcessor.process(dto, repo, context))
                                .orElse(null);
                        if (saved != null) {
                            totalWritten++;
                        }
                    } catch (SyncRunLostException lost) {
                        throw lost;
                    } catch (Exception e) {
                        log.warn(
                                "Failed to persist group milestone: iid={}, repo={}, error={}",
                                dto.iid(),
                                sanitizeForLog(repo.getNameWithOwner()),
                                e.getClass().getSimpleName());
                    }
                }
            }
        }

        log.info(
                "Completed group milestone sync: scopeId={}, group={}, milestones={}, repos={}, written={}",
                scopeId,
                safeGroupPath,
                collected.size(),
                repositoriesInGroup.size(),
                totalWritten);

        return GitLabListReader.resultOf(stop, totalWritten);
    }

    private int removeStaleMilestones(Long repositoryId, Set<Integer> syncedNumbers, ProcessingContext context) {
        List<Milestone> existing = milestoneRepository.findAllByRepository_Id(repositoryId);
        int removedCount = 0;
        for (Milestone milestone : existing) {
            if (!syncedNumbers.contains(milestone.getNumber())) {
                milestoneProcessor.delete(milestone.getId(), context);
                removedCount++;
            }
        }
        return removedCount;
    }
}
