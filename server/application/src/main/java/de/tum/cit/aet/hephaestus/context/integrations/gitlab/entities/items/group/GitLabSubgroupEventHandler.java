package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.dto.GitLabSubgroupEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Stores the group that GitLab reports after a {@code subgroup_*} event. The event itself says only that something
 * changed, and only a delivery admitted on its connection's route is handled.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSubgroupEventHandler extends GitLabEventHandling<GitLabSubgroupEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabSubgroupEventHandler.class);

    private final Groups groups;
    private final GitLabRouteWrites routeWrites;

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "subgroup";
    }

    @Override
    protected Class<GitLabSubgroupEventDTO> payloadType() {
        return GitLabSubgroupEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabSubgroupEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(event));
    }

    private void handleEvent(GitLabSubgroupEventDTO event) {
        String safeFullPath = sanitizeForLog(event.fullPath());
        log.debug(
                "Received subgroup event: eventName={}, fullPath={}, groupId={}, parentGroupId={}",
                event.eventName(),
                safeFullPath,
                event.groupId(),
                event.parentGroupId());

        Optional<GitLabEventPreparation.AdmittedRoute> route = GitLabEventPreparation.current();
        if (route.isEmpty()) {
            log.warn("Skipped subgroup event: reason=noAdmittedRoute, groupId={}", event.groupId());
            return;
        }
        applyReportedGroup(route.get(), event.groupId());
    }

    /**
     * Stores the group as GitLab reports it now, and only while it lies inside the connected group. Nothing is deleted
     * here: GitLab not reporting a group to one connection does not prove that it is gone. The next complete list of
     * the connected group's subgroups removes it.
     */
    private void applyReportedGroup(GitLabEventPreparation.AdmittedRoute route, long groupId) {
        Groups.Seen reported = GitLabEventPreparation.reportedGroup()
                .filter(group -> route.contains(group.fullPath()))
                .map(Groups.Seen::of)
                .orElse(null);
        if (reported == null || groupId == route.groupId() || !routeWrites.holdActive(route)) {
            log.info("Skipped subgroup event: reason=notReportedInsideConnectedGroup, groupId={}", groupId);
            return;
        }
        if (groups.find(route.connectionId(), route.serverId(), route.groupId()).isEmpty()) {
            log.info("Skipped subgroup event: reason=connectedGroupNotStored, groupId={}", groupId);
            return;
        }
        groups.store(route.connectionId(), route.serverId(), reported);
    }
}
