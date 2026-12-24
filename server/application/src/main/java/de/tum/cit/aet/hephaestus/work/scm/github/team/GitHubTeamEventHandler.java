package de.tum.cit.aet.hephaestus.work.scm.github.team;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermissionRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.work.scm.github.team.dto.GitHubTeamEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub team webhook events.
 *
 * <p><b>Subject tiers.</b> GitHub delivers {@code team} events with two different payload shapes and
 * the generic subject deriver keys them onto two different tiers:
 * <ul>
 *   <li>{@code created}/{@code edited}/{@code deleted} carry only an {@code organization} →
 *       {@code organization.team} (this handler).</li>
 *   <li>{@code added_to_repository}/{@code removed_from_repository} additionally carry a
 *       {@code repository} → {@code repository.team}, routed by {@link GitHubTeamRepositoryEventHandler}
 *       which delegates back into {@link #dispatchTeamEvent}.</li>
 * </ul>
 * Without the second registration the repo-permission actions would key to {@code repository.team},
 * which has no handler, and be silently ACK-dropped — team↔repo permission changes would only land at
 * the next full team sync.
 */
@Component
public class GitHubTeamEventHandler implements ProviderEventHandler<GitHubTeamEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "organization." + GitHubEventType.TEAM.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubTeamEventHandler.class);

    private final GitHubTeamProcessor teamProcessor;
    private final ScopeIdResolver scopeIdResolver;
    private final IdentityProviderLookup providers;
    private final TeamRepository teamRepository;
    private final RepositoryRepository repositoryRepository;
    private final TeamRepositoryPermissionRepository permissionRepository;
    private final GitHubAccessReader accessReader;
    private final GitHubReaderRemovals readerRemovals;
    private final SourceWrites sourceWrites;

    GitHubTeamEventHandler(
            GitHubTeamProcessor teamProcessor,
            ScopeIdResolver scopeIdResolver,
            IdentityProviderLookup providers,
            TeamRepository teamRepository,
            RepositoryRepository repositoryRepository,
            TeamRepositoryPermissionRepository permissionRepository,
            GitHubAccessReader accessReader,
            GitHubReaderRemovals readerRemovals,
            SourceWrites sourceWrites) {
        this.teamProcessor = teamProcessor;
        this.scopeIdResolver = scopeIdResolver;
        this.providers = providers;
        this.teamRepository = teamRepository;
        this.repositoryRepository = repositoryRepository;
        this.permissionRepository = permissionRepository;
        this.accessReader = accessReader;
        this.readerRemovals = readerRemovals;
        this.sourceWrites = sourceWrites;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubTeamEventDTO> payloadType() {
        return GitHubTeamEventDTO.class;
    }

    @Override
    public void handle(GitHubTeamEventDTO event, EventAttempt attempt) {
        dispatchTeamEvent(event, attempt::once);
    }

    /**
     * Dispatches one delivery through {@code once}, its handler's one write transaction. An event that adds a team to
     * a repository or removes it only names the pair. It stores the team's role there once a read of GitHub, made
     * before that transaction, confirms the access; a delivery that arrives again after a later removal therefore
     * grants nothing. It never removes access: the team may still reach the repository through a parent team, and the
     * next sync's reconciliation, which reads the whole team, removes what is gone. A confirmed removal still ends the
     * repository's reader proof at once: the team may have given some members their only access.
     */
    void dispatchTeamEvent(GitHubTeamEventDTO event, Consumer<Runnable> once) {
        if (isRepositoryAccessEvent(event)) {
            dispatchRepositoryAccessEvent(event, once);
        } else {
            dispatchOrganizationEvent(event, once);
        }
    }

    private void dispatchRepositoryAccessEvent(GitHubTeamEventDTO event, Consumer<Runnable> once) {
        Optional<ConfirmedRole> confirmed = confirmedRepositoryRole(event);
        if (confirmed.isEmpty()) {
            if (event.actionType() == GitHubEventAction.Team.REMOVED_FROM_REPOSITORY) {
                // The mirror may hold no permission row to delete, so the proof itself ends; that only narrows.
                once.accept(() -> readerRemovals.teamAccessRemoved(
                        event.repository() == null ? null : event.repository().id()));
            }
            log.debug("Left team repository access to the reconciliation: action={}", event.action());
            return;
        }
        once.accept(() -> sourceWrites.write(confirmed.get().grant(), () -> {
            handleAddedToRepository(event, gitHubProviderId(), confirmed.get().role());
            return null;
        }));
    }

    /** A team's role on a repository, and the connection that read it. */
    private record ConfirmedRole(String role, SourceGrant grant) {}

    private static boolean isRepositoryAccessEvent(GitHubTeamEventDTO event) {
        return event.actionType() == GitHubEventAction.Team.ADDED_TO_REPOSITORY
                || event.actionType() == GitHubEventAction.Team.REMOVED_FROM_REPOSITORY;
    }

    /**
     * The team's role on the repository when GitHub confirms the access, read without a transaction. Empty when the
     * event cannot be handled (it lacks the team, the organization or the repository, or no active workspace reads the
     * organization), when GitHub reports no access, and when a removal cannot be read. An addition that cannot be read
     * fails, and the delivery is retried.
     */
    private Optional<ConfirmedRole> confirmedRepositoryRole(GitHubTeamEventDTO event) {
        var teamDto = event.team();
        var repoRef = event.repository();
        String orgLogin = event.organization() != null ? event.organization().login() : null;
        if (teamDto == null
                || teamDto.id() == null
                || teamDto.slug() == null
                || orgLogin == null
                || repoRef == null
                || repoRef.fullName() == null) {
            log.warn("Received team repository event with missing data: action={}", event.action());
            return Optional.empty();
        }
        long teamId = teamDto.id();
        String[] ownerAndName = repoRef.fullName().split("/", 2);
        Optional<Long> scopeId = scopeIdResolver.findScopeIdByOrgLogin(orgLogin);
        SourceGrant grant = scopeId.flatMap(scope -> sourceWrites.find(scope, IntegrationKind.GITHUB))
                .orElse(null);
        if (ownerAndName.length != 2 || scopeId.isEmpty() || grant == null) {
            log.debug("Skipped team repository event: reason=noReadableScope, action={}", event.action());
            return Optional.empty();
        }
        try {
            return accessReader
                    .teamRepositoryRole(scopeId.get(), orgLogin, teamDto.slug(), ownerAndName[0], ownerAndName[1])
                    .filter(role -> accessReader.teamMatches(scopeId.get(), orgLogin, teamDto.slug(), teamId))
                    .map(role -> new ConfirmedRole(role, grant));
        } catch (RuntimeException readFailed) {
            if (event.actionType() != GitHubEventAction.Team.REMOVED_FROM_REPOSITORY) throw readFailed;
            log.warn(
                    "Left a team repository removal to the reconciliation: reason=unreadable, error={}",
                    readFailed.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private long gitHubProviderId() {
        return providers
                .findId(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow(() -> new IllegalStateException("GitHub provider not configured"));
    }

    /** A delayed creation or edit must not take a slug back from its new holder. */
    private void dispatchOrganizationEvent(GitHubTeamEventDTO event, Consumer<Runnable> once) {
        var teamDto = event.team();

        if (teamDto == null || teamDto.id() == null) {
            log.warn("Received team event with missing data: action={}", event.action());
            return;
        }

        String orgLogin = event.organization() != null ? event.organization().login() : null;
        Long organizationNativeId =
                event.organization() != null ? event.organization().id() : null;
        if (orgLogin == null || organizationNativeId == null) {
            log.warn("Received team event with missing organization: action={}", event.action());
            return;
        }

        long teamId = teamDto.id();
        log.debug(
                "Received team event: action={}, teamNativeId={}, organizationNativeId={}",
                event.action(),
                teamId,
                organizationNativeId);

        Long scopeId = scopeIdResolver.findScopeIdByOrgLogin(orgLogin).orElse(null);
        if (scopeId == null) {
            log.debug("Skipped team event: reason=noAssociatedScope, organizationNativeId={}", organizationNativeId);
            return;
        }
        EventContext context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                scopeId,
                null,
                DataSource.WEBHOOK,
                event.action(),
                UUID.randomUUID().toString(),
                IdentityProviderType.GITHUB);

        switch (event.actionType()) {
            case GitHubEventAction.Team.DELETED ->
                once.accept(() -> teamProcessor.delete(teamId, gitHubProviderId(), context));
            case GitHubEventAction.Team.CREATED, GitHubEventAction.Team.EDITED -> {
                SourceGrant grant =
                        sourceWrites.find(scopeId, IntegrationKind.GITHUB).orElse(null);
                if (teamDto.slug() != null
                        && grant != null
                        && accessReader.teamMatches(scopeId, orgLogin, teamDto.slug(), teamId)) {
                    once.accept(() -> sourceWrites.write(grant, () -> {
                        // The sync stores the organization before its teams, so an unknown one waits for it.
                        teamProcessor
                                .findOrganization(organizationNativeId, gitHubProviderId())
                                .ifPresentOrElse(
                                        organization -> teamProcessor.process(teamDto, organization, context),
                                        () -> log.info(
                                                "Left team change to reconciliation: reason=organizationNotStored,"
                                                        + " organizationNativeId={}",
                                                organizationNativeId));
                        return null;
                    }));
                } else {
                    log.debug("Left team change to reconciliation: reason=teamNotConfirmed, action={}", event.action());
                }
            }
            default -> log.debug("Skipped team event: reason=unhandledAction, action={}", event.action());
        }
    }

    private void handleAddedToRepository(GitHubTeamEventDTO event, long providerId, String role) {
        var repoRef = event.repository();
        var teamDto = event.team();

        if (repoRef == null || repoRef.id() == null) {
            log.warn("Skipped added_to_repository: reason=noRepository, teamName={}", sanitizeForLog(teamDto.name()));
            return;
        }

        var teamOpt = teamRepository.findByNativeIdAndProviderIdAndSlugIgnoreCase(
                Objects.requireNonNull(teamDto.id()), providerId, teamDto.slug());
        if (teamOpt.isEmpty()) {
            // A role for another team at this slug cannot keep the original team's reader proof alive.
            if (event.actionType() == GitHubEventAction.Team.REMOVED_FROM_REPOSITORY) {
                readerRemovals.teamAccessRemoved(repoRef.id());
            }
            log.debug(
                    "Skipped added_to_repository: reason=teamBindingNotFound, teamNativeId={}, teamName={}",
                    teamDto.id(),
                    sanitizeForLog(teamDto.name()));
            return;
        }

        var repoOpt = repositoryRepository.findByNativeIdAndProviderId(repoRef.id(), providerId);
        if (repoOpt.isEmpty()) {
            log.debug(
                    "Skipped added_to_repository: reason=repoNotMonitored, repoNativeId={}, repoName={}",
                    repoRef.id(),
                    sanitizeForLog(repoRef.fullName()));
            return;
        }

        Team team = teamOpt.get();
        Repository repo = repoOpt.get();

        TeamRepositoryPermission.PermissionLevel level = mapRestPermission(role);

        var existingOpt = permissionRepository.findByTeam_IdAndRepository_Id(team.getId(), repo.getId());
        if (existingOpt.isPresent()) {
            TeamRepositoryPermission existing = existingOpt.get();
            if (existing.getPermission() != level) {
                existing.setPermission(level);
                permissionRepository.save(existing);
                log.info(
                        "Updated team repo permission: teamName={}, repoName={}, permission={}",
                        sanitizeForLog(team.getName()),
                        sanitizeForLog(repo.getNameWithOwner()),
                        level);
            }
        } else {
            TeamRepositoryPermission permission = new TeamRepositoryPermission(team, repo, level);
            permissionRepository.save(permission);
            log.info(
                    "Created team repo permission: teamName={}, repoName={}, permission={}",
                    sanitizeForLog(team.getName()),
                    sanitizeForLog(repo.getNameWithOwner()),
                    level);
        }
    }

    /**
     * GitHub's REST API names a team's repository role {@code read}, {@code triage}, {@code write}, {@code maintain}
     * or {@code admin} (older payloads say {@code pull} and {@code push}), not the GraphQL enum used elsewhere.
     */
    private static TeamRepositoryPermission.PermissionLevel mapRestPermission(@Nullable String permission) {
        if (permission == null) {
            return TeamRepositoryPermission.PermissionLevel.READ;
        }
        return switch (permission.toLowerCase(Locale.ROOT)) {
            case "admin" -> TeamRepositoryPermission.PermissionLevel.ADMIN;
            case "maintain" -> TeamRepositoryPermission.PermissionLevel.MAINTAIN;
            case "push", "write" -> TeamRepositoryPermission.PermissionLevel.WRITE;
            case "triage" -> TeamRepositoryPermission.PermissionLevel.TRIAGE;
            default -> TeamRepositoryPermission.PermissionLevel.READ;
        };
    }
}
