package de.tum.cit.aet.hephaestus.work.integrations.gitlab.team;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.dto.GitLabSubgroupEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Handles GitLab subgroup webhook events for real-time team structure updates.
 * <p>
 * Processes {@code subgroup_*} events that are normalized to the "subgroup" event key by the webhook receiver.
 * <p>
 * Only a delivery admitted on its connection's route is handled: the team stored is the group GitLab reports.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSubgroupEventHandler extends GitLabEventHandling<GitLabSubgroupEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabSubgroupEventHandler.class);

    private final GitLabTeamProcessor teamProcessor;
    private final GitLabRouteWrites routeWrites;
    private final TeamRepository teamRepository;
    private final OrganizationRepository organizationRepository;

    GitLabSubgroupEventHandler(
            GitLabTeamProcessor teamProcessor,
            GitLabRouteWrites routeWrites,
            TeamRepository teamRepository,
            OrganizationRepository organizationRepository) {
        this.teamProcessor = teamProcessor;
        this.routeWrites = routeWrites;
        this.teamRepository = teamRepository;
        this.organizationRepository = organizationRepository;
    }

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
     * On a connection route the event only says that a subgroup changed: the team stored is the group GitLab reports
     * under that id now, and only while it lies inside the connected group. A team that another organization or none
     * holds is left to the team sync, which reads its parents. Nothing is deleted here: GitLab not reporting a group to one connection does not prove
     * it is gone, so a deleted subgroup's team stays until the next full team sync, which removes teams GitLab no longer
     * lists.
     */
    private void applyReportedGroup(GitLabEventPreparation.AdmittedRoute route, long groupId) {
        GitLabDescendantGroupResponse reported =
                GitLabEventPreparation.reportedGroup().orElse(null);
        if (reported == null
                || groupId == route.groupId()
                || !route.contains(reported.fullPath())
                || !routeWrites.holdActive(route)) {
            log.info("Skipped subgroup event: reason=notReportedInsideConnectedGroup, groupId={}", groupId);
            return;
        }
        Organization organization = organizationRepository
                .findByNativeIdAndProviderId(route.groupId(), route.providerId())
                .orElse(null);
        if (organization == null) {
            log.info("Skipped subgroup event: reason=connectedGroupNotStored, groupId={}", groupId);
            return;
        }
        long organizationId = Objects.requireNonNull(organization.getId());
        if (teamRepository
                .findByNativeIdAndProviderId(groupId, route.providerId())
                .filter(team -> !team.belongsTo(organizationId))
                .isPresent()) {
            log.info("Skipped subgroup event: reason=teamOfAnotherGroup, groupId={}", groupId);
            return;
        }
        teamProcessor.process(reported, organization, null);
    }
}
