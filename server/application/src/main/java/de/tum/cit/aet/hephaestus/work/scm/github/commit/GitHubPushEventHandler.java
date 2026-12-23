package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.inbox.AbstractProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubGitAccess;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenUnavailableException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitHub push webhook events for commit synchronization.
 * <p>
 * When a push event is received:
 * <ol>
 *   <li>Validates the event (skips branch deletions, empty pushes, non-default branches)</li>
 *   <li>If local git checkout is enabled: clone/fetch, walk commits, extract file changes</li>
 *   <li>Otherwise: persist commits from webhook payload data only</li>
 * </ol>
 *
 * @see <a href="https://docs.github.com/en/webhooks/webhook-events-and-payloads#push">
 *      GitHub Push Event Documentation</a>
 */
@Slf4j
@Component
public class GitHubPushEventHandler extends AbstractProviderEventHandler<GitHubPushEventDTO> {

    private static final String ZERO_SHA = "0000000000000000000000000000000000000000";

    private final GitRepositoryManager gitRepositoryManager;
    private final GitHubGitAccess gitAccess;
    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final CommitRepository commitRepository;
    private final CommitDetailsPersister persister;
    private final CommitAuthorResolver authorResolver;
    private final ApplicationEventPublisher eventPublisher;
    private final ScopeIdResolver scopeIdResolver;
    private final SourceWrites sourceWrites;
    private final TransactionTemplate transactions;

    public GitHubPushEventHandler(
            GitRepositoryManager gitRepositoryManager,
            GitHubGitAccess gitAccess,
            RepositoryRepository repositoryRepository,
            IdentityProviderLookup identityProviders,
            CommitRepository commitRepository,
            CommitDetailsPersister persister,
            CommitAuthorResolver authorResolver,
            ApplicationEventPublisher eventPublisher,
            ScopeIdResolver scopeIdResolver,
            SourceWrites sourceWrites,
            EventPayloadDeserializer deserializer,
            TransactionTemplate transactionTemplate) {
        super(
                IntegrationKind.GITHUB,
                "repository." + GitHubEventType.PUSH.getValue(),
                GitHubPushEventDTO.class,
                deserializer,
                transactionTemplate);
        this.gitRepositoryManager = gitRepositoryManager;
        this.gitAccess = gitAccess;
        this.repositoryRepository = repositoryRepository;
        this.identityProviders = identityProviders;
        this.commitRepository = commitRepository;
        this.persister = persister;
        this.authorResolver = authorResolver;
        this.eventPublisher = eventPublisher;
        this.scopeIdResolver = scopeIdResolver;
        this.sourceWrites = sourceWrites;
        this.transactions = transactionTemplate;
    }

    @Override
    protected void dispatchEvent(GitHubPushEventDTO event) {
        handleEvent(event);
    }

    @Override
    protected void handleEvent(GitHubPushEventDTO event) {
        String repoName =
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown";

        Long nativeId = event.repository() != null ? event.repository().id() : null;
        if (nativeId == null) {
            log.warn("Skipped push event: reason=missingRepositoryId, repoName={}", repoName);
            return;
        }

        var providerId =
                identityProviders.findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL);
        if (providerId.isEmpty()) {
            log.warn("Skipped push event: reason=githubProviderNotFound, repoName={}", repoName);
            return;
        }

        Repository repository = repositoryRepository
                .findByNativeIdAndProviderId(nativeId, providerId.get())
                .orElse(null);
        if (repository == null) {
            log.debug("Skipped push event: reason=repositoryNotFound, nativeId={}, repoName={}", nativeId, repoName);
            return;
        }

        if (event.deleted()) {
            log.debug("Skipped push event: reason=branchDeleted, ref={}, repoName={}", event.ref(), repoName);
            return;
        }

        if (event.commits() == null || event.commits().isEmpty()) {
            log.debug("Skipped push event: reason=noCommits, ref={}, repoName={}", event.ref(), repoName);
            return;
        }

        log.debug(
                "Received push event: branch={}, commitCount={}, forced={}, repoName={}",
                getBranchName(event.ref()),
                event.commits().size(),
                event.forced(),
                repoName);

        String defaultBranch = repository.getDefaultBranch();
        if (defaultBranch == null || !isDefaultBranch(event.ref(), defaultBranch)) {
            log.debug(
                    "Skipped push event: reason=notDefaultBranch, branch={}, defaultBranch={}, repoName={}",
                    getBranchName(event.ref()),
                    defaultBranch,
                    repoName);
            return;
        }

        // Only an active workspace with a GitHub connection has a clone. The payload serves every other repository.
        Long scopeId = resolveScopeId(repository);
        SourceGrant grant = !gitRepositoryManager.isEnabled() || scopeId == null
                ? null
                : sourceWrites.find(scopeId, IntegrationKind.GITHUB).orElse(null);
        if (grant == null) {
            log.debug(
                    "Skipped local git processing: reason=noActiveConnectionOrDisabled, scopeId={}, repoName={}",
                    scopeId,
                    repoName);
            processCommitsViaWebhook(event, repository, false);
            return;
        }
        processCommitsViaLocalGit(event, repository, grant);
    }

    /** Fetches the clone with the access of the workspace that handles the push. */
    private void processCommitsViaLocalGit(GitHubPushEventDTO event, Repository repository, SourceGrant grant) {
        long scopeId = grant.workspaceId();
        RepositoryKey key = new RepositoryKey(scopeId, repository.getId());
        String repoName = sanitizeForLog(repository.getNameWithOwner());
        String beforeSha = event.before();
        String afterSha = event.after();

        Optional<GitHubGitAccess.Access> access;
        try {
            // The repository row is of github.com, so access to another server cannot fetch it.
            access = gitAccess.of(scopeId).filter(found -> found.reaches(PersonSourceNamespace.GITHUB_DEFAULT_URL));
            if (access.isPresent()) {
                gitRepositoryManager.ensureRepository(
                        key,
                        GitCloneUrl.require(access.get().serverUrl(), repository.getNameWithOwner()),
                        access.get().token());
            }
        } catch (GitOperationException
                | ScmTokenUnavailableException
                | CredentialUnreadableException
                | EncryptionException
                | IllegalArgumentException
                | IllegalStateException e) {
            logGitFailure(repoName, e);
            processCommitsViaWebhook(event, repository, true);
            return;
        }
        if (access.isEmpty()) {
            log.info(
                    "Skipped local git processing: reason=noWorkspaceAccess, scopeId={}, repoName={}",
                    scopeId,
                    repoName);
            processCommitsViaWebhook(event, repository, true);
            return;
        }

        Long providerId = repository.getProviderId();
        var origin = new CommitDetailsPersister.Origin(
                        scopeId,
                        DataSource.WEBHOOK,
                        IdentityProviderType.GITHUB,
                        sha -> CommitUtils.buildCommitUrl(repository.getNameWithOwner(), sha),
                        email -> authorResolver.resolveByEmail(email, providerId, IdentityProviderType.GITHUB))
                .authorizedBy(grant);
        int[] failed = {0};
        try {
            gitRepositoryManager.forEachCommitInRange(
                    key,
                    isInitialPush(beforeSha) ? null : beforeSha,
                    afterSha,
                    shas -> commitRepository.findGitDetailsCapturedShas(repository.getId(), shas),
                    info -> {
                        if (persister.persist(info, repository, origin) == Outcome.FAILED) failed[0]++;
                    });

            log.info("Processed push commits via local git: repoName={}, failed={}", repoName, failed[0]);
        } catch (ConnectionEndedException e) {
            // Another workspace with this repository misses no commit: the backfill of each sync captures what is
            // missing.
            log.info("Stopped push processing: reason=connectionEnded, scopeId={}, repoName={}", scopeId, repoName);
            return;
        } catch (GitOperationException e) {
            logGitFailure(repoName, e);
            failed[0]++;
        }
        if (failed[0] > 0) processCommitsViaWebhook(event, repository, true);
    }

    private static void logGitFailure(@Nullable String repoName, RuntimeException e) {
        log.error(
                "Failed to process commits via local git, falling back to webhook: repoName={}, error={}",
                repoName,
                e.getClass().getSimpleName());
    }

    /**
     * Persists the push payload's commits, which carry file lists but no line statistics. As the
     * fallback after a local-git failure it stores no file count, so that a later capture or sync
     * supplies it.
     */
    private void processCommitsViaWebhook(GitHubPushEventDTO event, Repository repository, boolean asFallback) {
        transactions.executeWithoutResult(status -> {
            if (DeliveryInbox.current().claim("github.push.webhook"))
                persistWebhookCommits(event, repository, asFallback);
        });
    }

    private void persistWebhookCommits(GitHubPushEventDTO event, Repository repository, boolean asFallback) {
        String repoName = sanitizeForLog(repository.getNameWithOwner());
        int processed = 0;

        var commits = event.commits();
        if (commits == null) {
            return;
        }
        for (var webhookCommit : commits) {
            String message =
                    CommitDetailsPersister.fit(extractHeadline(webhookCommit.message()), Commit.MESSAGE_LENGTH);
            String messageBody = extractBody(webhookCommit.message());
            // webhookCommit.url() returns the API URL (api.github.com/...),
            // not the browser-facing HTML URL; build it ourselves.
            String htmlUrl = buildCommitUrl(repository.getNameWithOwner(), webhookCommit.sha());
            Instant authoredAt = webhookCommit.timestamp() != null ? webhookCommit.timestamp() : Instant.now();

            int added = webhookCommit.added() != null ? webhookCommit.added().size() : 0;
            int removed =
                    webhookCommit.removed() != null ? webhookCommit.removed().size() : 0;
            int modified =
                    webhookCommit.modified() != null ? webhookCommit.modified().size() : 0;
            int changedFiles = added + removed + modified;

            Long providerId = repository.getProviderId();
            var observation = new CommitObservation(
                    repository.getId(),
                    webhookCommit.sha(),
                    message,
                    messageBody,
                    htmlUrl,
                    authoredAt,
                    authoredAt, // committedAt = authoredAt (webhook doesn't distinguish)
                    pushActor(webhookCommit.author(), providerId),
                    pushActor(webhookCommit.committer(), providerId));
            observation.storePush(commitRepository, asFallback, changedFiles);

            publishCommitCreated(webhookCommit.sha(), repository);

            processed++;
        }

        log.info(
                "Processed push commits via webhook: processed={}, total={}, branch={}, fallback={}, repoName={}",
                processed,
                commits.size(),
                getBranchName(event.ref()),
                asFallback,
                repoName);
    }

    private CommitObservation.Actor pushActor(GitHubPushEventDTO.@Nullable CommitUser user, @Nullable Long providerId) {
        Long userId = authorResolver.resolveByLogin(user != null ? user.username() : null, providerId);
        return new CommitObservation.Actor(userId, user != null ? user.email() : null);
    }

    // Domain Event Publishing

    /** Publishes {@link ScmDomainEvent.CommitCreated} for a commit persisted from webhook data. */
    private void publishCommitCreated(String sha, Repository repository) {
        Commit commit = commitRepository
                .findByShaAndRepositoryId(sha, repository.getId())
                .orElse(null);
        if (commit == null) {
            log.debug("Cannot publish CommitCreated: commit not found after upsert: sha={}", sha);
            return;
        }

        ScmEventPayload.CommitData commitData = ScmEventPayload.CommitData.from(commit);
        EventContext context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                resolveScopeId(repository),
                RepositoryRef.from(repository),
                DataSource.WEBHOOK,
                null,
                UUID.randomUUID().toString(),
                IdentityProviderType.GITHUB);

        eventPublisher.publishEvent(new ScmDomainEvent.CommitCreated(commitData, context));
    }

    /**
     * Resolves the scope ID (workspace ID) for a repository.
     * <p>
     * Mirrors the resolution logic in {@link de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory}:
     * <ol>
     *   <li>For organization-owned repos: lookup by organization login</li>
     *   <li>For personal repos (no organization): lookup by repository nameWithOwner</li>
     *   <li>Fallback for org repos: if org lookup fails, try repository lookup</li>
     * </ol>
     *
     * @param repository the repository to resolve scope for
     * @return the scope ID, or null if no matching workspace found
     */
    @Nullable
    private Long resolveScopeId(Repository repository) {
        if (repository.getOrganization() != null) {
            String orgLogin = repository.getOrganization().getLogin();
            Long scopeId = scopeIdResolver.findScopeIdByOrgLogin(orgLogin).orElse(null);
            if (scopeId != null) {
                return scopeId;
            }
        }
        return scopeIdResolver
                .findScopeIdByRepositoryName(repository.getNameWithOwner())
                .orElse(null);
    }

    // Utility Methods

    private String getBranchName(String ref) {
        if (ref == null) return "unknown";
        if (ref.startsWith("refs/heads/")) {
            return ref.substring("refs/heads/".length());
        }
        return ref;
    }

    private boolean isDefaultBranch(String ref, String defaultBranch) {
        if (ref == null || defaultBranch == null) return false;
        return getBranchName(ref).equals(defaultBranch);
    }

    private boolean isInitialPush(String sha) {
        return sha == null || ZERO_SHA.equals(sha);
    }

    private String extractHeadline(@Nullable String message) {
        if (message == null || message.isBlank()) return "";
        int newlineIndex = message.indexOf('\n');
        if (newlineIndex > 0) {
            return message.substring(0, newlineIndex).trim();
        }
        return message.trim();
    }

    private @Nullable String extractBody(@Nullable String message) {
        if (message == null || message.isBlank()) return null;
        int newlineIndex = message.indexOf('\n');
        if (newlineIndex > 0 && newlineIndex < message.length() - 1) {
            return message.substring(newlineIndex + 1).trim();
        }
        return null;
    }

    private String buildCommitUrl(String nameWithOwner, String sha) {
        return CommitUtils.buildCommitUrl(nameWithOwner, sha);
    }
}
