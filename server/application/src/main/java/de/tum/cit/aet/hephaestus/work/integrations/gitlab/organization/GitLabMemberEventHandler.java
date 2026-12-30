package de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.dto.GitLabMemberEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.MembershipChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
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
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMemberEventHandler extends GitLabEventHandling<GitLabMemberEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabMemberEventHandler.class);

    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final GitLabRouteWrites routeWrites;
    private final GitLabUserService gitLabUserService;
    private final ErasedScmPeople erased;
    private final ProviderSyncLocks syncLocks;

    @Nullable
    private final WorkspaceOrganizationMembershipAdapter membershipListener;

    GitLabMemberEventHandler(
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            UserRepository userRepository,
            TeamRepository teamRepository,
            TeamMembershipRepository teamMembershipRepository,
            GitLabRouteWrites routeWrites,
            GitLabUserService gitLabUserService,
            ErasedScmPeople erased,
            ProviderSyncLocks syncLocks,
            @Nullable WorkspaceOrganizationMembershipAdapter membershipListener) {
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.routeWrites = routeWrites;
        this.gitLabUserService = gitLabUserService;
        this.erased = erased;
        this.syncLocks = syncLocks;
        this.membershipListener = membershipListener;
    }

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
        // The organization adapter runs a provider sync in this transaction. Keep the order of ProviderSyncLocks:
        // the person's keys, the workspace row, then the connection (#6803).
        var person = new PersonIdentity(route.get().providerId(), Long.toString(event.userId()), null);
        var read = GitLabEventPreparation.currentRead();
        if (read != null
                && reported.isPresent()
                && syncLocks.lock(route.get().workspaceId(), List.of(person)).isPresent()
                && routeWrites.holdActive(route.get())) {
            applyReportedMembership(read.fencingToken(), event.userId(), route.get(), reported.get());
        }
    }

    /**
     * Stores the membership GitLab reported for {@code userId}: in the connected group as an organization membership
     * at the highest effective access; in a subgroup as a team membership at the highest access the team sync also
     * reads (see {@link GitLabGroupMemberResponse}). No reported access removes the membership. Either way the person's workspace
     * membership then follows what the connected group's roster and teams still grant them.
     */
    void applyReportedMembership(
            ConnectionFencingToken grant,
            long userId,
            GitLabEventPreparation.AdmittedRoute route,
            GitLabEventPreparation.ReportedMembership membership) {
        long providerId = route.providerId();
        // An erased person is handled as one GitLab reports no access for: no membership is stored, and a stored one
        // is removed with the grant it gave (#6185).
        GitLabGroupMemberResponse highest = erased.erased(providerId, userId)
                ? null
                : membership.members().stream()
                        .max(Comparator.comparingInt(GitLabMemberEventHandler::accessLevel))
                        .orElse(null);
        if (membership.groupId() == route.groupId()) {
            Organization org = organizationRepository
                    .findByNativeIdAndProviderId(membership.groupId(), providerId)
                    .orElse(null);
            if (org == null) {
                log.debug("Organization not yet synced, skipping member event: groupId={}", membership.groupId());
                return;
            }
            if (highest == null) {
                userRepository.findByNativeIdAndProviderId(userId, providerId).ifPresent(user -> {
                    // No effective access to the group is no direct grant in it
                    // either, so the group's own team,
                    // which would otherwise keep them in the workspace until the
                    // next team sync, drops them too.
                    teamRepository
                            .findByNativeIdAndProviderId(membership.groupId(), providerId)
                            .ifPresent(team ->
                                    teamMembershipRepository.deleteByTeam_IdAndUser_Id(team.getId(), user.getId()));
                    removeMember(grant, org, user);
                });
                return;
            }
            User user = gitLabUserService.findOrCreateReportedUser(userId, providerId);
            if (user == null) {
                return;
            }
            OrganizationMemberRole role = GitLabGroupMemberSyncService.mapAccessLevel(highest.accessLevel());
            if (membershipRepository.upsertMembership(org.getId(), user.getId(), role, accessName(highest), null)
                    == 0) {
                // The database refused the row: an erasure committed after the check above.
                removeMember(grant, org, user);
                return;
            }
            log.info("Added/updated group member: orgId={}, userId={}, role={}", org.getId(), user.getId(), role);
            if (membershipListener != null) {
                membershipListener.onMemberAdded(new MembershipChangedEvent(
                        grant,
                        org.getId(),
                        org.getLogin(),
                        user.getId(),
                        user.getLogin(),
                        accessName(Objects.requireNonNull(highest))));
            }
            return;
        }
        Team team = teamRepository
                .findByNativeIdAndProviderId(membership.groupId(), providerId)
                .orElse(null);
        if (team == null) {
            log.debug("Team not yet synced, skipping member event: groupId={}", membership.groupId());
            return;
        }
        TeamMembership.Role role = highest == null ? null : GitLabTeamSyncService.mapAccessLevel(accessName(highest));
        Optional<Organization> connectedGroup =
                organizationRepository.findByNativeIdAndProviderId(route.groupId(), providerId);
        if (role == null) {
            userRepository.findByNativeIdAndProviderId(userId, providerId).ifPresent(user -> {
                teamMembershipRepository.deleteByTeam_IdAndUser_Id(team.getId(), user.getId());
                connectedGroup.ifPresent(org -> {
                    if (membershipListener != null) {
                        membershipListener.onMemberRemoved(new MembershipChangedEvent(
                                grant, org.getId(), org.getLogin(), user.getId(), user.getLogin(), null));
                    }
                });
            });
            return;
        }
        User user = gitLabUserService.findOrCreateReportedUser(userId, providerId);
        if (user == null) {
            return;
        }
        TeamMembership teamMembership = teamMembershipRepository
                .findById(new TeamMembership.Id(team.getId(), user.getId()))
                .orElseGet(() -> new TeamMembership(team, user, role));
        teamMembership.setRole(role);
        teamMembership.setNativeRole(accessName(Objects.requireNonNull(highest)));
        teamMembership.setMembershipOrigin(null);
        teamMembershipRepository.save(teamMembership);
        log.info("Added/updated team member: teamId={}, role={}", team.getId(), role);
        connectedGroup.ifPresent(org -> {
            if (membershipListener != null) {
                membershipListener.onMemberAdded(new MembershipChangedEvent(
                        grant,
                        org.getId(),
                        org.getLogin(),
                        user.getId(),
                        user.getLogin(),
                        accessName(Objects.requireNonNull(highest))));
            }
        });
    }

    private void removeMember(ConnectionFencingToken grant, Organization org, User user) {
        membershipRepository.deleteByOrganizationIdAndUserIdIn(org.getId(), List.of(user.getId()));
        log.info("Removed group member: orgId={}, userId={}", org.getId(), user.getId());
        if (membershipListener != null) {
            membershipListener.onMemberRemoved(new MembershipChangedEvent(
                    grant, org.getId(), org.getLogin(), user.getId(), user.getLogin(), null));
        }
    }

    private static int accessLevel(GitLabGroupMemberResponse member) {
        GitLabGroupMemberResponse.GitLabAccessLevel level = member.accessLevel();
        Integer value = level != null ? level.integerValue() : null;
        return value != null ? value : 0;
    }

    private static @Nullable String accessName(GitLabGroupMemberResponse member) {
        GitLabGroupMemberResponse.GitLabAccessLevel level = member.accessLevel();
        return level != null ? level.stringValue() : null;
    }
}
