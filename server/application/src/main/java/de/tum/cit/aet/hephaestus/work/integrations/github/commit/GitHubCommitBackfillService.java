package de.tum.cit.aet.hephaestus.work.integrations.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryAvailabilityProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import java.util.EnumMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Backfills missing commits across fetched branches without holding a transaction during Git I/O. */
@Service
@Slf4j
@RequiredArgsConstructor
public class GitHubCommitBackfillService {

    private final RepositoryAvailabilityProvider repositoryAvailabilityProvider;
    private final GitRepositoryManager gitRepositoryManager;
    private final GitCredentials credentials;
    private final CommitRepository commitRepository;
    private final CommitDetailsPersister persister;
    private final CommitAuthorResolver authorResolver;
    private final SourceWrites sourceWrites;

    /**
     * Backfills commits for a repository from its local bare git clone. Idempotent: a commit whose
     * details are captured is skipped, and a commit whose capture failed is retried next cycle.
     *
     * @return number of commits captured, or -1 if intentionally skipped
     */
    public int backfillCommits(SyncTarget syncTarget, Repository repository, Long scopeId) {
        if (repositoryAvailabilityProvider.isRepositoryUnavailable(scopeId, syncTarget.id())
                || !gitRepositoryManager.isEnabled()) {
            return -1;
        }

        Long repoId = repository.getId();
        RepositoryKey key = new RepositoryKey(scopeId, repoId);
        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        // The repository row is of github.com, so access to another server cannot fetch it.
        String cloneUrl = GitCloneUrl.require(PersonSourceNamespace.GITHUB_DEFAULT_URL, repository.getNameWithOwner());
        var credential = credentials
                .findForSync(scopeId, grant.connection().connectionId(), IntegrationKind.GITHUB, cloneUrl)
                .orElseThrow(
                        () -> new IllegalStateException("The workspace has no GitHub access for a commit backfill"));
        gitRepositoryManager.ensureRepository(key, cloneUrl, credential);

        Long providerId = repository.getProviderId();
        var origin = new CommitDetailsPersister.Origin(
                        scopeId,
                        DataSource.GRAPHQL_SYNC,
                        IdentityProviderType.GITHUB,
                        sha -> CommitUtils.buildCommitUrl(repository.getNameWithOwner(), sha),
                        email -> authorResolver.resolveByEmail(email, providerId, IdentityProviderType.GITHUB))
                .authorizedBy(grant);
        Map<Outcome, Integer> outcomes = new EnumMap<>(Outcome.class);
        gitRepositoryManager.forEachMissingCommit(
                key,
                shas -> commitRepository.findGitDetailsCapturedShas(repoId, shas),
                info -> outcomes.merge(
                        persister.persist(info, repository.ref(), origin, EventSteps.untracked()), 1, Integer::sum));
        if (outcomes.getOrDefault(Outcome.FAILED, 0) > 0) {
            throw new IllegalStateException("Commit capture failed for one or more commits");
        }
        log.info(
                "Completed commit backfill: repoId={}, capturedCommits={}, scope=all-branches",
                repoId,
                outcomes.getOrDefault(Outcome.CAPTURED, 0));
        return outcomes.getOrDefault(Outcome.CAPTURED, 0);
    }
}
