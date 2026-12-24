package de.tum.cit.aet.hephaestus.work.scm.github.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.team.dto.GitHubTeamEventDTO;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitHub teams.
 */
@Service
public class GitHubTeamProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubTeamProcessor.class);

    private final TeamRepository teamRepository;
    private final OrganizationRepository organizationRepository;
    private final IdentityProviderLookup providers;
    private final ApplicationEventPublisher eventPublisher;

    public GitHubTeamProcessor(
            TeamRepository teamRepository,
            OrganizationRepository organizationRepository,
            IdentityProviderLookup providers,
            ApplicationEventPublisher eventPublisher) {
        this.teamRepository = teamRepository;
        this.organizationRepository = organizationRepository;
        this.providers = providers;
        this.eventPublisher = eventPublisher;
    }

    /** The stored GitHub organization with this login. A GitLab group can have the same login (ADR 0012). */
    public @Nullable Organization findOrganization(String login) {
        var github = providers.findByType(IdentityProviderType.GITHUB).stream()
                .map(IdentityProviderLookup.Provider::id)
                .toList();
        return organizationRepository
                .findByLoginIgnoreCaseAndProviderIdIn(login, github)
                .orElse(null);
    }

    /** The stored GitHub organization with this ID. */
    public Optional<Organization> findOrganization(long nativeId, long providerId) {
        return organizationRepository.findByNativeIdAndProviderId(nativeId, providerId);
    }

    /**
     * Stores the team as one of {@code organization}, whose ID GitHub named together with the team.
     */
    @Transactional
    public @Nullable Team process(
            GitHubTeamEventDTO.GitHubTeamDTO dto, Organization organization, @NonNull EventContext context) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped team processing: reason=nullOrMissingId");
            return null;
        }

        String slug = dto.slug() != null ? dto.slug() : dto.name();
        Team team = teamRepository.findOrCreateForWrite(Objects.requireNonNull(dto.id()), organization, slug);
        String orgLogin = organization.getLogin();
        boolean isNew = team.getName() == null;

        // Update fields
        if (dto.name() != null) {
            team.setName(dto.name());
        }
        if (dto.description() != null) {
            team.setDescription(dto.description());
        }
        // htmlUrl is required - use DTO value or construct from org and team slug/name
        if (dto.htmlUrl() != null) {
            team.setHtmlUrl(dto.htmlUrl());
        } else if (team.getHtmlUrl() == null && dto.slug() != null) {
            // Construct htmlUrl from org and slug as fallback
            team.setHtmlUrl("https://github.com/orgs/" + orgLogin + "/teams/" + dto.slug());
            log.debug("Constructed htmlUrl from org and slug for team: teamSlug={}", dto.slug());
        } else if (team.getHtmlUrl() == null && dto.name() != null) {
            // Fallback: use name if slug is not available
            team.setHtmlUrl("https://github.com/orgs/" + orgLogin + "/teams/" + dto.name());
            log.debug("Constructed htmlUrl from org and name for team: teamName={}", dto.name());
        }
        if (dto.privacy() != null) {
            team.setPrivacy(mapPrivacy(dto.privacy()));
        }
        if (dto.createdAt() != null) {
            team.setCreatedAt(dto.createdAt());
        }
        if (dto.updatedAt() != null) {
            team.setUpdatedAt(dto.updatedAt());
        }

        Team saved = teamRepository.save(team);
        if (isNew) {
            eventPublisher.publishEvent(new ScmDomainEvent.TeamCreated(ScmEventPayload.TeamData.from(saved), context));
            log.debug("Created team: teamId={}, teamSlug={}", saved.getId(), saved.getName());
        } else {
            eventPublisher.publishEvent(new ScmDomainEvent.TeamUpdated(
                    ScmEventPayload.TeamData.from(saved), Set.of("name", "description"), context));
            log.debug("Updated team: teamId={}, teamSlug={}", saved.getId(), saved.getName());
        }

        return saved;
    }

    /**
     * Delete a team by its ID.
     * <p>
     * IMPORTANT: Clears all associated memberships and repository permissions
     * before deletion. While cascade REMOVE handles the deletion automatically,
     * clearing the collections ensures no stale references remain in the
     * persistence context.
     *
     * @param nativeId the team's native provider ID
     * @param providerId the provider that issued the native ID
     * @param context event context with scope information
     */
    @Transactional
    public void delete(Long nativeId, long providerId, @NonNull EventContext context) {
        if (nativeId == null) {
            return;
        }

        teamRepository.findByNativeIdAndProviderId(nativeId, providerId).ifPresent(team -> {
            Long teamId = team.getId();
            String teamName = team.getName();

            // Clear collections to avoid stale references in persistence context
            team.getMemberships().clear();
            team.getRepoPermissions().clear();

            teamRepository.delete(team);
            eventPublisher.publishEvent(new ScmDomainEvent.TeamDeleted(teamId, teamName, context));
            log.info("Deleted team: teamId={}, teamSlug={}", teamId, teamName);
        });
    }

    private Team.Privacy mapPrivacy(String privacy) {
        if (privacy == null) {
            log.debug("Team privacy is null, using VISIBLE as default");
            return Team.Privacy.VISIBLE;
        }
        return switch (privacy.toLowerCase(Locale.ROOT)) {
            case "secret" -> Team.Privacy.SECRET;
            // "visible" from GraphQL, "closed" from REST API - both map to VISIBLE
            case "visible", "closed" -> Team.Privacy.VISIBLE;
            default -> {
                log.warn("Unknown team privacy '{}', using VISIBLE as default", privacy);
                yield Team.Privacy.VISIBLE;
            }
        };
    }
}
