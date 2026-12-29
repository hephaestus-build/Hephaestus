package de.tum.cit.aet.hephaestus.work.scm.github.common;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.work.spi.ScopeIdResolver;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Factory for creating ProcessingContext instances.
 * <p>
 * This factory creates contexts for repository-scoped webhook events (issues, PRs, etc.)
 * and sync operations. A webhook supplies its workspace. A sync can find one by name.
 * <p>
 * <b>Repository filtering:</b> Events are filtered against the configured scope filter
 * (e.g., {@code hephaestus.sync.filters.allowed-repositories}) to prevent processing
 * events for repositories that exist in the database but shouldn't be synced.
 * <p>
 * <b>Installation events are handled differently:</b>
 * Installation events (installation, installation_repositories, installation_target) are
 * account-level events without repository context. They use the installation ID directly
 * to resolve the scope via the host application's scope repository.
 * These handlers don't use ProcessingContext.
 */
@NamedInterface(name = "github-common", propagate = false)
@Service
public class ProcessingContextFactory {

    private static final Logger log = LoggerFactory.getLogger(ProcessingContextFactory.class);

    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final ScopeIdResolver scopeIdResolver;
    private final RepositoryScopeFilter repositoryScopeFilter;

    public ProcessingContextFactory(
            RepositoryRepository repositoryRepository,
            IdentityProviderLookup identityProviders,
            ScopeIdResolver scopeIdResolver,
            RepositoryScopeFilter repositoryScopeFilter) {
        this.repositoryRepository = repositoryRepository;
        this.identityProviders = identityProviders;
        this.scopeIdResolver = scopeIdResolver;
        this.repositoryScopeFilter = repositoryScopeFilter;
    }

    /**
     * Create a ProcessingContext for a webhook event.
     * <p>
     * This method applies the configured repository scope filter to ensure events
     * are only processed for repositories that are explicitly allowed. A repository
     * may exist in the database (from workspace configuration) but still be filtered
     * out from active syncing.
     */
    @Transactional(readOnly = true)
    public Optional<ProcessingContext> forWebhookEvent(Event delivery, GitHubWebhookEvent event) {
        return forWebhookRepository(event.repository(), event.action(), delivery.workspaceId());
    }

    /**
     * Create a ProcessingContext for one issue of a relationship event ({@code sub_issues},
     * {@code issue_dependencies}): the repository the payload names for that issue, filtered like
     * {@link #forWebhookEvent}, or the delivering repository when it names none.
     */
    @Transactional(readOnly = true)
    public Optional<ProcessingContext> forRelatedIssue(
            ProcessingContext delivering, @Nullable GitHubRepositoryRefDTO namedRepository, String action) {
        if (namedRepository == null) return Optional.of(delivering);
        return forWebhookRepository(namedRepository, action, delivering.scopeId())
                .map(related -> {
                    Repository repository = Objects.requireNonNull(related.repository());
                    Repository deliveredRepository = delivering.repository();
                    Long scopeId = delivering.scopeId();
                    if (scopeId != null
                            && (deliveredRepository == null
                                    || !Objects.equals(deliveredRepository.getId(), repository.getId()))
                            && !repositoryScopeFilter.isRepositoryMonitored(scopeId, repository.getId())) {
                        scopeId = null;
                    }
                    return ProcessingContext.forWebhook(scopeId, repository, action, IdentityProviderType.GITHUB);
                });
    }

    private Optional<ProcessingContext> forWebhookRepository(
            @Nullable GitHubRepositoryRefDTO ref, String action, @Nullable Long scopeId) {
        if (ref == null || ref.fullName() == null) {
            log.warn("Skipped webhook event: reason=missingRepositoryData, action={}", action);
            return Optional.empty();
        }

        String repoFullName = ref.fullName();

        // Check filter BEFORE database lookup to avoid unnecessary queries
        if (!repositoryScopeFilter.isRepositoryAllowed(repoFullName, ref.id())) {
            log.debug(
                    "Skipped webhook event: reason=repositoryFiltered, repoName={}, action={}",
                    sanitizeForLog(repoFullName),
                    action);
            return Optional.empty();
        }

        var providerId =
                identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL);
        if (providerId.isEmpty()) {
            log.warn(
                    "Skipped webhook event: reason=githubProviderNotFound, repoName={}, action={}",
                    sanitizeForLog(repoFullName),
                    action);
            return Optional.empty();
        }

        // After a rename another repository can take the old name; only the id stays with the repository.
        Repository repository = (ref.id() != null
                        ? repositoryRepository.findByNativeIdAndProviderId(ref.id(), providerId.get())
                        : repositoryRepository.findByNameWithOwnerAndProviderId(repoFullName, providerId.get()))
                .orElse(null);

        if (repository == null) {
            log.debug(
                    "Skipped webhook event: reason=repositoryNotFound, repoName={}, action={}",
                    sanitizeForLog(repoFullName),
                    action);
            return Optional.empty();
        }

        ProcessingContext context =
                ProcessingContext.forWebhook(scopeId, repository, action, IdentityProviderType.GITHUB);

        return Optional.of(context);
    }

    /**
     * Create a ProcessingContext for a sync operation.
     */
    @Transactional(readOnly = true)
    public ProcessingContext forSync(Repository repository) {
        Long scopeId = resolveScopeId(repository);
        return ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB);
    }

    /**
     * Resolves the scope ID (workspace ID) for a repository.
     * <p>
     * Resolution strategy:
     * <ol>
     *   <li>For organization-owned repos: lookup by organization login</li>
     *   <li>For personal repos (no organization): lookup by repository nameWithOwner</li>
     *   <li>Fallback for org repos: if org lookup fails, try repository lookup</li>
     * </ol>
     * <p>
     * This ensures activity events are tracked for ALL repository types, not just
     * organization-owned ones.
     *
     * @param repository the repository to resolve scope for
     * @return the scope ID, or null if no matching workspace found
     */
    private @Nullable Long resolveScopeId(Repository repository) {
        // Try organization-based lookup first (most common case)
        if (repository.getOrganization() != null) {
            String orgLogin = repository.getOrganization().getLogin();
            Long scopeId = scopeIdResolver.findScopeIdByOrgLogin(orgLogin).orElse(null);
            if (scopeId != null) {
                return scopeId;
            }
            // Organization lookup failed - fall through to repository-based lookup
            log.debug(
                    "Organization lookup failed for repo, trying repository-based lookup: repositoryId={}, organizationId={}",
                    repository.getId(),
                    repository.getOrganization().getId());
        }

        // Personal repo or fallback: lookup by repository nameWithOwner
        // This finds the workspace that has this repository in its monitored list
        return scopeIdResolver
                .findScopeIdByRepositoryName(repository.getNameWithOwner())
                .orElse(null);
    }
}
