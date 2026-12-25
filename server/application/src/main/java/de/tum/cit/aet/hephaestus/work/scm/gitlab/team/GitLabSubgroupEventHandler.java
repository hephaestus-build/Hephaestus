package de.tum.cit.aet.hephaestus.work.scm.gitlab.team;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.dto.GitLabSubgroupEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabEventInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteWrites;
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
public class GitLabSubgroupEventHandler implements ProviderEventHandler<GitLabSubgroupEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITLAB, GitLabEventType.SUBGROUP.getValue());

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
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitLabSubgroupEventDTO> payloadType() {
        return GitLabSubgroupEventDTO.class;
    }

    @Override
    public void handle(GitLabSubgroupEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitLabSubgroupEventDTO event) {
        String safeFullPath = sanitizeForLog(event.fullPath());
        log.debug(
                "Received subgroup event: eventName={}, fullPath={}, groupId={}, parentGroupId={}",
                event.eventName(),
                safeFullPath,
                event.groupId(),
                event.parentGroupId());

        Optional<GitLabEventInterceptor.AdmittedRoute> route = GitLabEventInterceptor.current();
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
    private void applyReportedGroup(GitLabEventInterceptor.AdmittedRoute route, long groupId) {
        GitLabDescendantGroupResponse reported =
                GitLabEventInterceptor.reportedGroup().orElse(null);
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
