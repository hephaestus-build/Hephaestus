package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryAvailabilityProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import java.util.EnumMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Backfills missing commits across fetched branches without holding a transaction during Git I/O. */
@Service
@Slf4j
@RequiredArgsConstructor
public class GitHubCommitBackfillService {

    private final RepositoryAvailabilityProvider repositoryAvailabilityProvider;
    private final GitRepositoryManager gitRepositoryManager;
    private final InstallationTokenProvider tokenProvider;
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
        String cloneUrl = GitCloneUrl.require("https://github.com", repository.getNameWithOwner());
        String token = resolveToken(syncTarget);
        gitRepositoryManager.ensureRepository(key, cloneUrl, token);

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
                info -> outcomes.merge(persister.persist(info, repository, origin), 1, Integer::sum));
        if (outcomes.getOrDefault(Outcome.FAILED, 0) > 0) {
            throw new IllegalStateException("Commit capture failed for one or more commits");
        }
        log.info(
                "Completed commit backfill: repoId={}, capturedCommits={}, scope=all-branches",
                repoId,
                outcomes.getOrDefault(Outcome.CAPTURED, 0));
        return outcomes.getOrDefault(Outcome.CAPTURED, 0);
    }

    /**
     * Resolves the authentication token for git operations.
     *
     * @param syncTarget the sync target with auth info
     * @return the token, or null for public repos
     */
    @Nullable
    private String resolveToken(SyncTarget syncTarget) {
        if (syncTarget.authMode() == AuthMode.PERSONAL_ACCESS_TOKEN) {
            return syncTarget.personalAccessToken();
        }
        if (syncTarget.installationId() != null && tokenProvider.isAppConfigured()) {
            return tokenProvider.installationToken(syncTarget.installationId());
        }
        return null;
    }
}
