package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.dto.GitLabMemberEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Handles GitLab member webhook events for real-time group membership updates.
 * <p>
 * Processes {@code user_add_to_group}, {@code user_remove_from_group}, and
 * {@code user_update_for_group} events that are normalized to the "member"
 * event key by the webhook receiver.
 * <p>
 * This closes the gap where membership changes between scheduled syncs were
 * invisible, allowing removed users to retain access until the next restart.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMemberEventHandler extends GitLabEventHandling<GitLabMemberEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabMemberEventHandler.class);

    private final Groups groups;
    private final GroupWorkspaceMembers workspaceMembers;
    private final ProviderUserRepository users;
    private final GitLabRouteWrites routeWrites;
    private final GitLabUserService gitLabUserService;
    private final ErasedScmPeople erased;
    private final ProviderSyncLocks syncLocks;

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "member";
    }

    @Override
    protected Class<GitLabMemberEventDTO> payloadType() {
        return GitLabMemberEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabMemberEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(event));
    }

    private void handleEvent(GitLabMemberEventDTO event) {
        String safeGroupPath = sanitizeForLog(event.groupPath());
        log.debug(
                "Received member event: eventName={}, groupPath={}, userNativeId={}, access={}",
                event.eventName(),
                safeGroupPath,
                event.userId(),
                event.groupAccess());

        // The event only says that a membership changed: the membership stored is the one GitLab reports now, so a
        // forged or stale event can neither grant, change nor remove access. Without an admitted route nothing is
        // written.
        Optional<GitLabEventPreparation.AdmittedRoute> route = GitLabEventPreparation.current();
        if (route.isEmpty()) {
            log.warn("Skipped member event: reason=noAdmittedRoute, groupPath={}", safeGroupPath);
            return;
        }
        Optional<GitLabEventPreparation.ReportedMembership> reported = GitLabEventPreparation.reportedMembership();
        // The workspace's members change in this transaction. Keep the order of ProviderSyncLocks:
        // the person's keys, the workspace row, then the connection (#6803).
        var person = new PersonIdentity(route.get().serverId(), Long.toString(event.userId()), null);
        var read = GitLabEventPreparation.currentRead();
        if (read != null
                && reported.isPresent()
                && syncLocks.lock(route.get().workspaceId(), List.of(person)).isPresent()
                && routeWrites.holdActive(route.get())) {
            applyReportedMembership(read.fencingToken(), event.userId(), route.get(), reported.get());
        }
    }

    /**
     * Stores every way into the group that GitLab reported for {@code userId}, and removes the others. Either way the
     * person's workspace membership then follows what the connected group and the groups below it still give.
     */
    void applyReportedMembership(
            ConnectionFencingToken grant,
            long userId,
            GitLabEventPreparation.AdmittedRoute route,
            GitLabEventPreparation.ReportedMembership membership) {
        long serverId = route.serverId();
        boolean connectedGroup = membership.groupId() == route.groupId();
        Group root =
                groups.find(grant.connectionId(), serverId, route.groupId()).orElse(null);
        Group group = connectedGroup
                ? root
                : groups.find(grant.connectionId(), serverId, membership.groupId())
                        .orElse(null);
        if (root == null || group == null) {
            log.debug("Skipped member event: reason=groupNotStored, groupId={}", membership.groupId());
            return;
        }
        // An erased person is handled as one GitLab reports no access for: no membership is stored, and a stored one
        // is removed with what it gave (#6185).
        if (membership.grants().isEmpty() || erased.erased(serverId, userId)) {
            users.findByNativeIdAndServerId(userId, serverId).ifPresent(user -> {
                groups.removeMember(group.getId(), user.getId());
                if (connectedGroup) workspaceMembers.left(grant, root, user.getId());
                else workspaceMembers.changed(grant, root, user.getId());
                log.info("Removed group member: groupId={}, userId={}", group.getId(), user.getId());
            });
            return;
        }
        ProviderUser user = gitLabUserService.findOrCreateReportedUser(userId, serverId);
        if (user == null) return;
        groups.replaceMember(
                group.getId(),
                user.getId(),
                membership.grants().stream()
                        .map(way -> new Groups.Member(
                                user, way.origin(), way.accessLevel(), way.fromGroupNativeId(), way.expiresAt()))
                        .toList());
        // The database leaves out a person whose erasure committed after the check above. The stored rows decide.
        workspaceMembers.changed(grant, root, user.getId());
        log.info("Stored group member: groupId={}, userId={}", group.getId(), user.getId());
    }
}
