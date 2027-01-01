package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ConnectionRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ProjectRead;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Reads the milestones of a project and of the connected group. A project's list names the milestones of the groups
 * above it too, but not on every GitLab server, so the group is asked itself as well.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GitLabMilestoneSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneSyncService.class);

    private final GitLabListReader lists;
    private final GitLabMilestoneProcessor milestones;
    private final GitLabProjectAdmission admission;
    private final ActiveConnections connections;
    private final RepositorySources repositorySources;

    /** Reads all milestones that the work of a project can have. A complete list removes the others. */
    public SyncResult syncMilestones(Long scopeId, Project project) {
        return admission
                .capture(scopeId, project)
                .map(read -> syncMilestones(scopeId, project, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncMilestones(Long scopeId, Project project, ProjectRead read) {
        var synced = new AtomicInteger();
        Set<Long> listed = new HashSet<>();
        Stop stop;
        try {
            stop = lists.eachPage(
                    scopeId,
                    new GitLabListReader.Query<>(
                            "GetProjectMilestones",
                            Map.of("fullPath", project.getPathWithNamespace()),
                            "project",
                            "gid://gitlab/Project/" + read.nativeId(),
                            "milestones",
                            GitLabMilestoneDTO::fromGraphQlNode),
                    () -> new PageStart<>(admission.renewed(read), Instant.now()),
                    (start, page) -> {
                        for (GitLabMilestoneDTO milestone : page.entries()) {
                            listed.add(milestone.nativeId());
                            if (admission
                                    .write(
                                            start.read(),
                                            () -> milestones.process(
                                                    milestone, project.getServerId(), project, start.at()))
                                    .isPresent()) synced.incrementAndGet();
                        }
                    });
        } catch (ConnectionEndedException ended) {
            // The connection of the read ended or came back as a new one: this list proves no deletion.
            log.info("Stopped milestone list: reason=connectionEnded, scopeId={}", scopeId);
            return SyncResult.completed(0);
        }

        int removed = stop == null
                ? admission
                        .write(read, () -> milestones.removeUnlisted(project.getId(), listed))
                        .orElse(0)
                : 0;
        log.info(
                "Synced milestones: scopeId={}, projectPath={}, milestoneCount={}, removedCount={}, stop={}",
                scopeId,
                sanitizeForLog(project.getPathWithNamespace()),
                synced,
                removed,
                stop);
        return GitLabListReader.resultOf(stop, synced.get());
    }

    /** The processor lets a read begun after a milestone's last write settle an equal version. */
    private record PageStart<R>(R read, Instant at) {}

    /** Reads the milestones of the connected group, of the groups above it and of those below it. It removes none. */
    public SyncResult syncGroupMilestones(Long scopeId) {
        ActiveConnection connection = ScmReadTarget.active(connections, scopeId, IntegrationKind.GITLAB)
                .orElse(null);
        Long groupId =
                connection == null ? null : GroupFacts.groupOf(connection).orElse(null);
        ConnectionRead read = ScmReadTarget.serverId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .flatMap(serverId -> admission.captureConnection(scopeId, serverId))
                .orElse(null);
        if (groupId == null || read == null || read.groupPath().isBlank()) {
            log.debug("Skipped group milestones: reason=noConnectedGroup, scopeId={}", scopeId);
            return SyncResult.completed(0);
        }
        var synced = new AtomicInteger();
        @Nullable Stop stop;
        try {
            stop = lists.eachPage(
                    scopeId,
                    new GitLabListReader.Query<>(
                            "GetGroupMilestones",
                            Map.of("fullPath", read.groupPath(), "includeAncestors", true, "includeDescendants", true),
                            "group",
                            "gid://gitlab/Group/" + groupId,
                            "milestones",
                            GitLabMilestoneDTO::fromGraphQlNode),
                    () -> new PageStart<>(admission.renewed(read), Instant.now()),
                    (start, page) -> {
                        for (GitLabMilestoneDTO milestone : page.entries()) {
                            // The descendants include projects. Their own lists read their milestones.
                            if (milestone.groupMilestone()
                                    && admission
                                            .writeGroup(
                                                    start.read(),
                                                    () -> milestones.process(
                                                            milestone, read.serverId(), null, start.at()))
                                            .isPresent()) synced.incrementAndGet();
                        }
                    });
        } catch (ConnectionEndedException ended) {
            log.info("Stopped group milestone list: reason=connectionEnded, scopeId={}", scopeId);
            return SyncResult.completed(0);
        }
        log.info("Synced group milestones: scopeId={}, milestoneCount={}, stop={}", scopeId, synced, stop);
        return GitLabListReader.resultOf(stop, synced.get());
    }
}
