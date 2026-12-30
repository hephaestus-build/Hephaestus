package de.tum.cit.aet.hephaestus.work.integrations.github.team;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.integrations.github.team.dto.GitHubMembershipEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub membership webhook events (team member changes).
 */
@Component
public class GitHubMembershipEventHandler extends WorkEventHandling<GitHubMembershipEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubMembershipEventHandler.class);

    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final IdentityProviderLookup identityProviders;
    private final TeamRepository teamRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final GitHubAccessReader accessReader;
    private final GitHubReaderRemovals readerRemovals;
    private final SourceWrites sourceWrites;

    GitHubMembershipEventHandler(
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            IdentityProviderLookup identityProviders,
            TeamRepository teamRepository,
            TeamMembershipRepository teamMembershipRepository,
            GitHubAccessReader accessReader,
            GitHubReaderRemovals readerRemovals,
            SourceWrites sourceWrites) {
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.identityProviders = identityProviders;
        this.teamRepository = teamRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.accessReader = accessReader;
        this.readerRemovals = readerRemovals;
        this.sourceWrites = sourceWrites;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "organization.membership";
    }

    @Override
    protected Class<GitHubMembershipEventDTO> payloadType() {
        return GitHubMembershipEventDTO.class;
    }

    /**
     * The event names the team and the person whose membership changed; what is stored is the membership GitHub
     * reports now, read before the write transaction. A delivery that arrives again after a later change cannot restore
     * the older membership.
     */
    @Override
    protected void handlePayload(Event delivery, GitHubMembershipEventDTO event, EventSteps attempt) {
        Optional<CurrentMembership> current = currentMembership(delivery, event);
        if (current.isEmpty()) return;
        writeOnce(attempt, () -> apply(event, current.get()));
    }

    /** The person's role in the team as GitHub reports it now and the connection that read it, or neither. */
    private record CurrentMembership(
            TeamMembership.@Nullable Role role, @Nullable SourceGrant grant) {
        static final CurrentMembership NONE = new CurrentMembership(null, null);
    }

    /**
     * The person's team membership now, read without a transaction. Empty when the event cannot be handled: it lacks
     * the team, the person or the organization, it is not an addition or removal, or no active workspace reads the
     * organization. A removal that cannot be read is applied, because removing is the safe direction.
     */
    private Optional<CurrentMembership> currentMembership(Event delivery, GitHubMembershipEventDTO event) {
        var memberDto = event.member();
        var teamDto = event.team();
        var organization = event.organization();
        boolean removed = event.actionType() == GitHubEventAction.Membership.REMOVED;
        if (memberDto == null
                || memberDto.id() == null
                || teamDto == null
                || teamDto.id() == null
                || organization == null) {
            log.warn("Received membership event with missing data: action={}", event.action());
            return Optional.empty();
        }
        if (!removed && event.actionType() != GitHubEventAction.Membership.ADDED) {
            log.debug("Skipped membership event: reason=unhandledAction, action={}", event.action());
            return Optional.empty();
        }
        Optional<Long> scopeId = Optional.ofNullable(delivery.workspaceId());
        if (scopeId.isEmpty()) {
            log.debug("Skipped membership event: reason=noWorkspace, action={}", event.action());
            return Optional.empty();
        }
        SourceGrant grant =
                sourceWrites.find(scopeId.get(), IntegrationKind.GITHUB).orElse(null);
        if (teamDto.slug() == null || grant == null) {
            // A workspace that cannot read GitHub still applies a removal: removing access is the safe direction.
            log.debug("Membership event without a GitHub read: reason=unreadable, action={}", event.action());
            return removed ? Optional.of(CurrentMembership.NONE) : Optional.empty();
        }
        try {
            var current = accessReader.teamRole(scopeId.get(), organization.login(), teamDto.slug(), memberDto.id());
            if ((!removed || current.isPresent())
                    && !accessReader.teamMatches(scopeId.get(), organization.login(), teamDto.slug(), teamDto.id())) {
                return removed ? Optional.of(CurrentMembership.NONE) : Optional.empty();
            }
            return Optional.of(current.map(role -> new CurrentMembership(
                            "maintainer".equals(role) ? TeamMembership.Role.MAINTAINER : TeamMembership.Role.MEMBER,
                            grant))
                    .orElse(CurrentMembership.NONE));
        } catch (RuntimeException readFailed) {
            if (!removed) throw readFailed;
            log.warn(
                    "Applied team membership removal without reading GitHub: error={}",
                    readFailed.getClass().getSimpleName());
            return Optional.of(CurrentMembership.NONE);
        }
    }

    private void apply(GitHubMembershipEventDTO event, CurrentMembership current) {
        var memberDto = event.member();
        var teamDto = event.team();

        log.debug(
                "Received membership event: action={}, userNativeId={}, teamNativeId={}, organizationNativeId={}",
                event.action(),
                memberDto.getDatabaseId(),
                teamDto.id(),
                event.organization() != null ? event.organization().id() : null);

        // Resolve GitHub provider ID for user upsert
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        long teamId = Objects.requireNonNull(teamDto.id());

        var role = current.role();
        var grant = current.grant();
        boolean removal = event.actionType() == GitHubEventAction.Membership.REMOVED;
        if ((!removal || role != null)
                && !erased.erased(providerId, Objects.requireNonNull(memberDto.getDatabaseId()))) {
            var stored =
                    teamRepository.findByNativeIdAndProviderIdAndSlugIgnoreCase(teamId, providerId, teamDto.slug());
            if (stored.isPresent() && role != null && grant != null) {
                // The person's row commits in a transaction of its own, so the connection is held before it.
                sourceWrites.write(grant, () -> {
                    User user = userProcessor.ensureExists(memberDto, providerId);
                    if (user == null) {
                        log.warn(
                                "Skipped membership event: reason=userNotFound, userNativeId={}",
                                memberDto.getDatabaseId());
                    } else {
                        storeMembership(stored.get(), user, role);
                    }
                    return null;
                });
                return;
            }
            // An answer for another team cannot settle an addition or disprove an explicit removal.
            if (stored.isEmpty() && !removal) {
                log.warn("Skipped membership event: reason=teamBindingNotFound, teamId={}", teamId);
                return;
            }
        }

        // A listing may have found the person through the team even when the mirror holds no membership.
        readerRemovals.removedFromOrganization(
                providerId, memberDto.getDatabaseId(), event.organization().login());
        teamRepository
                .findByNativeIdAndProviderId(teamId, providerId)
                .ifPresent(team ->
                        userProcessor.stored(memberDto, providerId).ifPresent(user -> handleMemberRemoved(team, user)));
    }

    private void storeMembership(Team team, User user, TeamMembership.Role role) {
        var existing = teamMembershipRepository.findByTeam_IdAndUser_Id(team.getId(), user.getId());
        if (existing.isPresent()) {
            if (existing.get().getRole() != role
                    || !role.name().equals(existing.get().getNativeRole())) {
                existing.get().setNativeRole(role.name());
                existing.get().setRole(role);
                teamMembershipRepository.save(existing.get());
            }
            return;
        }
        var membership = new TeamMembership(team, user, role);
        membership.setNativeRole(role.name());
        teamMembershipRepository.save(membership);
        log.info("Created team membership: userId={}, teamName={}", user.getId(), sanitizeForLog(team.getName()));
    }

    private void handleMemberRemoved(Team team, User user) {
        // Delete the membership if it exists
        if (!teamMembershipRepository.existsByTeam_IdAndUser_Id(team.getId(), user.getId())) {
            log.debug(
                    "Skipped membership removal: reason=notFound, userId={}, teamName={}",
                    user.getId(),
                    sanitizeForLog(team.getName()));
            return;
        }

        teamMembershipRepository.deleteByTeam_IdAndUser_Id(team.getId(), user.getId());
        log.info("Removed team membership: userId={}, teamName={}", user.getId(), sanitizeForLog(team.getName()));
    }
}
