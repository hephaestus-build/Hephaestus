package de.tum.cit.aet.hephaestus.work.integrations.gitlab.commit;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributor;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Backfills missing commits across fetched branches without holding a transaction during Git I/O. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabCommitBackfillService {

    private final GitLabProjectAdmission admission;

    private static final Logger log = LoggerFactory.getLogger(GitLabCommitBackfillService.class);

    /**
     * Matches a {@code Co-authored-by: Name <email>} trailer line. Case-insensitive
     * to tolerate both {@code Co-authored-by:} and {@code Co-Authored-By:} variants
     * that different clients emit.
     */
    private static final Pattern CO_AUTHORED_BY_PATTERN =
            Pattern.compile("(?im)^\\s*co-authored-by:\\s*([^<]+?)\\s*<([^>]+)>\\s*$");

    private final SyncTargetProvider syncTargetProvider;
    private final GitRepositoryManager gitRepositoryManager;
    private final GitLabRepositoryFetch repositoryFetch;
    private final CommitRepository commitRepository;
    private final CommitDetailsPersister persister;
    private final CommitContributorRepository contributorRepository;
    private final CommitAuthorResolver authorResolver;

    public GitLabCommitBackfillService(
            GitRepositoryManager gitRepositoryManager,
            GitLabRepositoryFetch repositoryFetch,
            CommitRepository commitRepository,
            CommitDetailsPersister persister,
            CommitContributorRepository contributorRepository,
            CommitAuthorResolver authorResolver,
            SyncTargetProvider syncTargetProvider,
            GitLabProjectAdmission admission) {
        this.admission = admission;
        this.syncTargetProvider = syncTargetProvider;
        this.gitRepositoryManager = gitRepositoryManager;
        this.repositoryFetch = repositoryFetch;
        this.commitRepository = commitRepository;
        this.persister = persister;
        this.contributorRepository = contributorRepository;
        this.authorResolver = authorResolver;
    }

    /**
     * Backfills commits for a GitLab repository from its local git clone. Idempotent: a commit whose
     * details are captured is skipped, and a commit whose capture failed is retried next cycle.
     *
     * @return sync result with the count of commits captured; an error result with count 0 when
     *     local Git checkout is disabled
     * @throws RepositoryFetchException if GitLab gave no Git objects
     */
    public SyncResult backfillCommits(Long scopeId, Repository repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> backfillCommits(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult backfillCommits(Long scopeId, Repository repository, GitLabProjectAdmission.ProjectRead read) {
        if (syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITLAB).stream()
                .anyMatch(target -> (target.repositoryNameWithOwner().equals(repository.getNameWithOwner())
                                || target.nativeId().equals(repository.getNativeId()))
                        && syncTargetProvider.isRepositoryUnavailable(scopeId, target.id()))) {
            return SyncResult.abortedError(0);
        }
        if (!gitRepositoryManager.isEnabled()) {
            log.warn(
                    "Skipped JGit commit backfill: reason=gitDisabled, repoId={}, repoName={} — caller should fall"
                            + " through to REST commit sync",
                    repository.getId(),
                    sanitizeForLog(repository.getNameWithOwner()));
            return SyncResult.abortedError(0);
        }

        Long repoId = repository.getId();
        RepositoryKey key = new RepositoryKey(scopeId, repoId);
        String repoName = sanitizeForLog(repository.getNameWithOwner());
        try {
            String serverUrl = repositoryFetch.fetch(
                    key, repository.getNameWithOwner(), read.connection().connectionId());

            Long providerId = repository.getProviderId();
            var origin = new CommitDetailsPersister.Origin(
                    scopeId,
                    DataSource.GRAPHQL_SYNC,
                    IdentityProviderType.GITLAB,
                    sha -> CommitUtils.buildGitLabCommitUrl(serverUrl, repository.getNameWithOwner(), sha),
                    email -> authorResolver.resolveByEmail(email, providerId, IdentityProviderType.GITLAB),
                    (commit, details, authorId, committerId) -> {
                        persistParents(repoId, details);
                        upsertContributors(commit.getId(), details, authorId, committerId, providerId);
                    },
                    null);
            Map<Outcome, Integer> outcomes = new EnumMap<>(Outcome.class);
            gitRepositoryManager.forEachMissingCommit(
                    key,
                    shas -> commitRepository.findGitDetailsCapturedShas(repoId, shas),
                    info -> outcomes.merge(
                            admission
                                    .write(
                                            read,
                                            () -> persister.persist(
                                                    info, RepositoryRef.of(repository), origin, EventSteps.untracked()))
                                    .orElse(Outcome.FAILED),
                            1,
                            Integer::sum));
            log.info(
                    "Completed commit backfill: repoId={}, capturedCommits={}, failedCommits={}, scope=all-branches",
                    repoId,
                    outcomes.getOrDefault(Outcome.CAPTURED, 0),
                    outcomes.getOrDefault(Outcome.FAILED, 0));
            int captured = outcomes.getOrDefault(Outcome.CAPTURED, 0);
            return admission.current(read) ? SyncResult.completed(captured) : SyncResult.completed(0);
        } catch (RepositoryFetchException e) {
            throw e;
        } catch (GitRepositoryManager.GitOperationException e) {
            log.error(
                    "Commit backfill failed (git operation): repoId={}, repoName={}, error={}",
                    repoId,
                    repoName,
                    e.getClass().getSimpleName());
            return SyncResult.abortedError(0);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error(
                    "Commit backfill failed: repoId={}, repoName={}, error={}",
                    repoId,
                    repoName,
                    e.getClass().getSimpleName(),
                    e);
            return SyncResult.abortedError(0);
        }
    }

    /**
     * The REST-first path in {@link GitLabCommitSyncService} feeds the same columns from
     * {@code parent_ids}; both derive the same values, so order does not matter. A root commit writes
     * {@code parent_count = 0} so "no parents" is distinguishable from "not populated".
     */
    private void persistParents(Long repositoryId, CommitDetails details) {
        List<String> parents = details.parentShas();
        commitRepository.updateParentMetadataBySha(
                repositoryId, details.sha(), parents.size(), parents.isEmpty() ? null : String.join(",", parents));
    }

    /**
     * Writes contributor rows for the primary author, committer, and any
     * {@code Co-authored-by:} trailers in the commit body.
     *
     * <p>Mirrors {@code CommitMetadataEnrichmentService} on the GitHub side:
     * <ul>
     *   <li>ordinal 0 / role {@code AUTHOR} — primary git author</li>
     *   <li>ordinal 0 / role {@code COMMITTER} — git committer (same email as
     *       author on most commits but distinct for merge/rebase/cherry-pick)</li>
     *   <li>ordinal 1+ / role {@code CO_AUTHOR} — parsed from
     *       {@code Co-authored-by: Name <email>} trailers, deduplicated on email
     *       against the primary author</li>
     * </ul>
     */
    private void upsertContributors(
            Long commitId, CommitDetails info, @Nullable Long authorId, @Nullable Long committerId, Long providerId) {
        if (info.authorEmail() != null && !info.authorEmail().isBlank()) {
            contributorRepository.upsertContributor(
                    commitId, authorId, CommitContributor.Role.AUTHOR.name(), info.authorName(), info.authorEmail(), 0);
        }

        if (info.committerEmail() != null && !info.committerEmail().isBlank()) {
            contributorRepository.upsertContributor(
                    commitId,
                    committerId,
                    CommitContributor.Role.COMMITTER.name(),
                    info.committerName(),
                    info.committerEmail(),
                    0);
        }

        List<CoAuthor> coAuthors = parseCoAuthors(info.messageBody(), info.authorEmail());
        for (int i = 0; i < coAuthors.size(); i++) {
            CoAuthor ca = coAuthors.get(i);
            Long coAuthorUserId = authorResolver.resolveByEmail(ca.email(), providerId, IdentityProviderType.GITLAB);
            contributorRepository.upsertContributor(
                    commitId, coAuthorUserId, CommitContributor.Role.CO_AUTHOR.name(), ca.name(), ca.email(), i + 1);
        }
    }

    /**
     * Parse {@code Co-authored-by:} trailers out of a commit message body,
     * lower-casing the email and deduplicating against the primary author's
     * email so the primary author is never double-counted as a co-author.
     */
    private List<CoAuthor> parseCoAuthors(@Nullable String messageBody, @Nullable String primaryAuthorEmail) {
        if (messageBody == null || messageBody.isBlank()) {
            return List.of();
        }

        String primaryLower = primaryAuthorEmail != null ? primaryAuthorEmail.toLowerCase(Locale.ROOT) : null;
        Set<String> seenEmails = new HashSet<>();
        if (primaryLower != null) {
            seenEmails.add(primaryLower);
        }

        List<CoAuthor> result = new ArrayList<>();
        Matcher matcher = CO_AUTHORED_BY_PATTERN.matcher(messageBody);
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            String email = matcher.group(2).trim();
            if (email.isEmpty()) {
                continue;
            }
            String emailLower = email.toLowerCase(Locale.ROOT);
            if (!seenEmails.add(emailLower)) {
                continue;
            }
            result.add(new CoAuthor(name.isEmpty() ? null : name, email));
        }
        return result;
    }

    private record CoAuthor(@Nullable String name, String email) {}
}
