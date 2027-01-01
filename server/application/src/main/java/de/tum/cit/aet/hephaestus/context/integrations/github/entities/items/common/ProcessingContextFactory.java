package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the context of a GitHub repository event. The delivery supplies the workspace.
 * The installation handlers use the installation ID directly.
 */
@Service
public class ProcessingContextFactory {

    private static final Logger log = LoggerFactory.getLogger(ProcessingContextFactory.class);

    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final RepositoryScopeFilter repositoryScopeFilter;
    private final ConnectedRepositoryRepository connected;

    public ProcessingContextFactory(
            RepositoryRepository repositoryRepository,
            IdentityProviderLookup identityProviders,
            RepositoryScopeFilter repositoryScopeFilter,
            ConnectedRepositoryRepository connected) {
        this.repositoryRepository = repositoryRepository;
        this.identityProviders = identityProviders;
        this.repositoryScopeFilter = repositoryScopeFilter;
        this.connected = connected;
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
                            && connected
                                    .findByWorkspaceIdAndSourceRepositoryId(scopeId, repository.getId())
                                    .isEmpty()) {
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

        var serverId = identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL);
        if (serverId.isEmpty()) {
            log.warn(
                    "Skipped webhook event: reason=githubProviderNotFound, repoName={}, action={}",
                    sanitizeForLog(repoFullName),
                    action);
            return Optional.empty();
        }

        // After a rename another repository can take the old name; only the id stays with the repository.
        Repository repository = (ref.id() != null
                        ? repositoryRepository.findByNativeIdAndServerId(ref.id(), serverId.get())
                        : repositoryRepository.findByNameWithOwnerAndServerId(repoFullName, serverId.get()))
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
}
