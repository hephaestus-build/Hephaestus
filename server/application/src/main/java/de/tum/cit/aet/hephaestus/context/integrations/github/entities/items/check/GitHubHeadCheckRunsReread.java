package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Reads the check runs of an open pull request's head again when its stored list has not finished and last changed
 * within the last day. A read can lag its hook, and otherwise only the next suite or status of the head that ends reads
 * again, so this read can still record that the checks finished. A list that stays unfinished for a day is left as
 * it is.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GitHubHeadCheckRunsReread {

    static final Duration RECENT = Duration.ofHours(24);

    private final IdentityProviderLookup providers;
    private final RepositoryRepository repositories;
    private final PullRequestRepository pullRequests;
    private final GitHubCommitCheckRuns checkRuns;
    private final HeadCheckRunsRecorder recorder;
    private final Clock clock;

    /** Reads the heads again and stops the sync if the job or the connection ends. */
    public void reread(long scopeId, String nameWithOwner) {
        try {
            rereadHeads(scopeId, nameWithOwner);
        } catch (RuntimeException e) {
            rethrowIfStopped(e);
            log.warn(
                    "Check run re-read failed: repoName={}, error={}",
                    sanitizeForLog(nameWithOwner),
                    e.getClass().getSimpleName());
        }
    }

    private void rereadHeads(long scopeId, String nameWithOwner) {
        // The same name can belong to a repository of another provider, a GitLab project or a GitHub Enterprise one.
        var repository = providers
                .findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .flatMap(serverId -> repositories.findByNameWithOwnerAndServerId(nameWithOwner, serverId))
                .orElse(null);
        if (repository == null) return;
        var since = clock.instant().minus(RECENT);
        var heads = new LinkedHashSet<String>();
        for (var pr : pullRequests.findAllByRepository_IdAndStateAndHeadCheckRunsIsNotNull(
                repository.getId(), GitHubWork.State.OPEN)) {
            HeadCheckRuns runs = pr.getHeadCheckRuns();
            if (runs != null
                    && runs.sha().equals(pr.getHeadRefOid())
                    && !runs.finished()
                    && runs.observedAt().isAfter(since)) heads.add(runs.sha());
        }
        var context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB);
        for (String sha : heads) {
            checkRuns.read(
                    scopeId,
                    nameWithOwner,
                    sha,
                    runs -> recorder.observe(repository.getId(), runs, context, EventSteps.untracked()),
                    true);
        }
    }
}
