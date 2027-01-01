package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabRepositoryFetch;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabPushEventDTO.CommitInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the commits of a push that {@link GitLabPushEventHandler} admitted: from a walk of the local clone, with
 * line-level diff statistics, or from the payload, which is also the fallback when the walk fails. It also fetches the
 * clone for a push that is not walked, so practice reviews see fresh refs. Each commit is written in its own
 * transaction that first holds the project admission stored and the connection's lifecycle lock.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabPushCommits {

    private static final Logger log = LoggerFactory.getLogger(GitLabPushCommits.class);
    private static final String ZERO_SHA = "0000000000000000000000000000000000000000";

    private final CommitRepository commitRepository;
    private final CommitDetailsPersister persister;
    private final GitRepositoryManager gitRepositoryManager;
    private final GitLabRepositoryFetch repositoryFetch;
    private final CommitAuthorResolver authorResolver;
    private final SyncTargetProvider syncTargetProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabRouteWrites routeWrites;

    private final TransactionTemplate transactions;
    private final GitLabProjectAdmission admission;

    GitLabPushCommits(
            CommitRepository commitRepository,
            CommitDetailsPersister persister,
            GitRepositoryManager gitRepositoryManager,
            GitLabRepositoryFetch repositoryFetch,
            CommitAuthorResolver authorResolver,
            SyncTargetProvider syncTargetProvider,
            ApplicationEventPublisher eventPublisher,
            GitLabRouteWrites routeWrites,
            TransactionTemplate transactionTemplate,
            GitLabProjectAdmission admission) {
        this.commitRepository = commitRepository;
        this.persister = persister;
        this.gitRepositoryManager = gitRepositoryManager;
        this.repositoryFetch = repositoryFetch;
        this.authorResolver = authorResolver;
        this.syncTargetProvider = syncTargetProvider;
        this.eventPublisher = eventPublisher;
        this.routeWrites = routeWrites;
        this.transactions = transactionTemplate;
        this.admission = admission;
    }

    /** Fetches so the mirror is current for practice reviews; commits on other branches are not walked. */
    void fetchForNonDefaultBranch(GitLabPushEventDTO event, Project project, GitLabProjectAdmission.ProjectRead read) {
        try {
            long scopeId = read.connection().workspaceId();
            if (!syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITLAB)) {
                return;
            }
            repositoryFetch.fetch(
                    new RepositoryKey(scopeId, project.getId()),
                    project.getPathWithNamespace(),
                    read.connection().connectionId());
            log.debug(
                    "Fetched non-default branch push: ref={}, repo={}",
                    sanitizeForLog(event.ref()),
                    sanitizeForLog(project.getPathWithNamespace()));
        } catch (GitOperationException
                | CredentialUnreadableException
                | EncryptionException
                | IllegalArgumentException
                | IllegalStateException e) {
            log.warn(
                    "Non-default branch fetch failed: repo={}, error={}",
                    sanitizeForLog(project.getPathWithNamespace()),
                    e.getClass().getSimpleName());
        }
    }

    // Local git path (enriched with line-level diff stats)

    void processCommitsViaLocalGit(
            GitLabPushEventDTO event,
            Project project,
            Long scopeId,
            GitLabProjectAdmission.ProjectRead read,
            EventSteps attempt) {
        String repoName = sanitizeForLog(project.getPathWithNamespace());
        String beforeSha = event.before();
        String afterSha = event.after();
        if (afterSha == null) {
            processCommitsViaWebhook(event, project, true, read, attempt);
            return;
        }

        RepositoryKey key = new RepositoryKey(scopeId, project.getId());
        String serverUrl;
        try {
            serverUrl = repositoryFetch.fetch(
                    key, project.getPathWithNamespace(), read.connection().connectionId());
        } catch (GitOperationException
                | CredentialUnreadableException
                | EncryptionException
                | IllegalArgumentException
                | IllegalStateException e) {
            logGitFailure(repoName, e);
            processCommitsViaWebhook(event, project, true, read, attempt);
            return;
        }

        Long serverId = project.getServerId();
        var origin = new CommitDetailsPersister.Origin(
                scopeId,
                DataSource.WEBHOOK,
                IdentityProviderType.GITLAB,
                sha -> CommitUtils.buildGitLabCommitUrl(serverUrl, project.getPathWithNamespace(), sha),
                email -> authorResolver.resolveByEmail(email, serverId, IdentityProviderType.GITLAB));
        int[] failed = {0};
        try {
            gitRepositoryManager.forEachCommitInRange(
                    key,
                    isInitialPush(beforeSha) ? null : beforeSha,
                    afterSha,
                    shas -> commitRepository.findGitDetailsCapturedShas(project.getId(), shas),
                    info -> {
                        if (capture(info, project, origin, read, attempt) == Outcome.FAILED) failed[0]++;
                    });

            log.info("Processed push commits via local git: repoName={}, failed={}", repoName, failed[0]);
        } catch (GitOperationException e) {
            logGitFailure(repoName, e);
            failed[0]++;
        }
        if (failed[0] > 0) processCommitsViaWebhook(event, project, true, read, attempt);
    }

    /**
     * Captures one commit in a transaction that holds the admission. The persister joins it, so a commit that it
     * reports as failed ends this transaction with an {@link UnexpectedRollbackException}, and one whose rows the
     * database refuses at the flush fails only here. Neither may stop the walk before the neighbours.
     */
    private Outcome capture(
            CommitDetails details,
            Project project,
            CommitDetailsPersister.Origin origin,
            GitLabProjectAdmission.ProjectRead read,
            EventSteps attempt) {
        try {
            return Objects.requireNonNull(transactions.execute(status ->
                    mayWrite(read) ? persister.persist(details, project.ref(), origin, attempt) : Outcome.FAILED));
        } catch (UnexpectedRollbackException reported) {
            return Outcome.FAILED;
        } catch (DataAccessException | TransactionException e) {
            log.warn(
                    "Commit capture failed: sha={}, repoId={}, cause={}",
                    details.sha(),
                    project.getId(),
                    e.getClass().getSimpleName());
            return Outcome.FAILED;
        }
    }

    private static void logGitFailure(@Nullable String repoName, RuntimeException e) {
        log.error(
                "Failed to process commits via local git, falling back to webhook: repoName={}, error={}",
                repoName,
                e.getClass().getSimpleName());
    }

    // Webhook-only path (file lists without line-level stats)

    /**
     * Persists the push payload's commits, one transaction each so one bad commit does not roll back
     * its neighbours. As the fallback after a local-git failure it stores no file count and
     * no file list, so that a later capture or sync supplies them.
     */
    void processCommitsViaWebhook(
            GitLabPushEventDTO event,
            Project project,
            boolean asFallback,
            GitLabProjectAdmission.ProjectRead read,
            EventSteps attempt) {
        List<CommitInfo> commits = event.commits();
        if (commits == null || commits.isEmpty()) {
            return;
        }

        int created = 0;
        RuntimeException failure = null;
        for (CommitInfo commit : commits) {
            if (commit.id() == null || commit.id().isBlank()) {
                continue;
            }
            try {
                Boolean written = transactions.execute(status -> {
                    if (!mayWrite(read)) return false;
                    return persistWebhookCommit(
                            commit, project, asFallback, read.connection().workspaceId(), attempt);
                });
                if (Boolean.TRUE.equals(written)) created++;
            } catch (DataAccessException | TransactionException | IllegalStateException e) {
                if (failure == null) failure = e;
                log.warn(
                        "Failed to upsert commit: sha={}, repoId={}, error={}",
                        commit.id(),
                        project.getId(),
                        e.getClass().getSimpleName());
            }
        }

        if (created > 0) {
            log.info(
                    "Created commits from push event: repoId={}, created={}, total={}, fallback={}",
                    project.getId(),
                    created,
                    commits.size(),
                    asFallback);
        }
        if (failure != null) throw failure;
    }

    private boolean persistWebhookCommit(
            CommitInfo commit, Project project, boolean asFallback, long scopeId, EventSteps attempt) {
        String sha = Objects.requireNonNull(commit.id());
        if (!attempt.claim("gitlab.push.webhook." + project.getId() + "." + sha)) return false;
        Instant authoredAt = parseTimestamp(commit.timestamp());
        int changedFiles = commit.changedFilesCount();
        String authorEmail = commit.author() != null ? commit.author().email() : null;

        var observation = new CommitObservation(
                project.getId(),
                sha,
                extractHeadline(commit.message(), commit.title()),
                extractBody(commit.message()),
                commit.url(),
                authoredAt,
                authoredAt,
                new CommitObservation.Actor(null, authorEmail),
                // The webhook does not name the committer. The author is often another person, so it stays empty.
                new CommitObservation.Actor(null, null));
        observation.storePush(commitRepository, asFallback, changedFiles);

        if (!asFallback) {
            persistWebhookFileChanges(sha, commit, project);
        }
        publishCommitCreated(sha, project, scopeId);
        return true;
    }

    /**
     * Persists file changes from webhook payload (filenames + change type, no line stats).
     */
    private void persistWebhookFileChanges(String sha, CommitInfo commitInfo, Project project) {
        boolean hasFiles = (commitInfo.added() != null && !commitInfo.added().isEmpty())
                || (commitInfo.modified() != null && !commitInfo.modified().isEmpty())
                || (commitInfo.removed() != null && !commitInfo.removed().isEmpty());

        if (!hasFiles) {
            return;
        }

        Commit commitEntity =
                commitRepository.findByShaAndRepositoryId(sha, project.getId()).orElse(null);
        // A Git capture owns the file list: the webhook's names would add a second row for each file.
        if (commitEntity == null || commitEntity.getGitDetailsCapturedAt() != null) {
            return;
        }

        // The file list of an erased author goes with their message.
        if (commitRepository.isAuthoredTextErased(project.getId(), sha)) return;

        addFileChanges(commitEntity, commitInfo.added(), CommitFileChange.ChangeType.ADDED);
        addFileChanges(commitEntity, commitInfo.modified(), CommitFileChange.ChangeType.MODIFIED);
        addFileChanges(commitEntity, commitInfo.removed(), CommitFileChange.ChangeType.REMOVED);

        commitRepository.save(commitEntity);
    }

    // Domain event publishing

    private void publishCommitCreated(String sha, Project project, long scopeId) {
        Commit commit =
                commitRepository.findByShaAndRepositoryId(sha, project.getId()).orElse(null);
        if (commit == null) {
            return;
        }

        ScmEventPayload.CommitData commitData = ScmEventPayload.CommitData.from(commit);
        EventContext context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                scopeId,
                project.ref(),
                DataSource.WEBHOOK,
                null,
                UUID.randomUUID().toString(),
                IdentityProviderType.GITLAB);

        eventPublisher.publishEvent(new ScmDomainEvent.CommitCreated(commitData, context));
    }

    // Scope resolution

    /**
     * For a write transaction after the git fetch: whether the delivery may still write, which means its connection is
     * still active, held so until the transaction ends.
     */
    private boolean mayWrite(GitLabProjectAdmission.ProjectRead read) {
        return GitLabEventPreparation.current().map(routeWrites::holdActive).orElse(false) && admission.hold(read);
    }

    // Utility methods

    private static String extractHeadline(@Nullable String fullMessage, @Nullable String title) {
        if (title != null && !title.isBlank()) return CommitDetailsPersister.fit(title, Commit.MESSAGE_LENGTH);
        if (fullMessage == null || fullMessage.isBlank()) return "(no message)";
        int newline = fullMessage.indexOf('\n');
        String headline = newline > 0 ? fullMessage.substring(0, newline).trim() : fullMessage.trim();
        return CommitDetailsPersister.fit(headline, Commit.MESSAGE_LENGTH);
    }

    @Nullable
    private static String extractBody(@Nullable String fullMessage) {
        if (fullMessage == null) return null;
        int newline = fullMessage.indexOf('\n');
        if (newline < 0 || newline + 1 >= fullMessage.length()) return null;
        String body = fullMessage.substring(newline + 1).trim();
        return body.isEmpty() ? null : body;
    }

    private static Instant parseTimestamp(@Nullable String timestamp) {
        if (timestamp == null || timestamp.isBlank()) return Instant.now();
        try {
            return OffsetDateTime.parse(timestamp).toInstant();
        } catch (DateTimeParseException e) {
            return Instant.now();
        }
    }

    private static void addFileChanges(
            Commit commit, @Nullable List<String> filenames, CommitFileChange.ChangeType changeType) {
        if (filenames == null) return;
        for (String filename : filenames) {
            if (filename == null || filename.isBlank()) continue;
            CommitFileChange fc = new CommitFileChange();
            fc.setFilename(CommitDetailsPersister.fit(filename, CommitFileChange.FILENAME_LENGTH));
            fc.setChangeType(changeType);
            commit.addFileChange(fc);
        }
    }

    private boolean isInitialPush(@Nullable String sha) {
        return sha == null || ZERO_SHA.equals(sha);
    }
}
