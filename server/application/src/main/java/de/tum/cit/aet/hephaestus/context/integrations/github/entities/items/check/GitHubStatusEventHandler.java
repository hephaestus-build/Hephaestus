package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.dto.GitHubStatusEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Handles GitHub {@code status} (commit status) webhook events. */
@Component
public class GitHubStatusEventHandler extends WorkEventHandling<GitHubStatusEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubStatusEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubHeadCheckProcessor headCheckProcessor;
    private final GitHubPullRequestSyncService syncService;
    private final PullRequestRepository pullRequestRepository;
    private final GitHubCommitCheckRuns checkRuns;
    private final HeadCheckRunsRecorder checkRunsRecorder;
    private final TransactionTemplate transactionTemplate;

    public GitHubStatusEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubHeadCheckProcessor headCheckProcessor,
            GitHubPullRequestSyncService syncService,
            PullRequestRepository pullRequestRepository,
            GitHubCommitCheckRuns checkRuns,
            HeadCheckRunsRecorder checkRunsRecorder,
            TransactionTemplate transactionTemplate) {
        this.contextFactory = contextFactory;
        this.headCheckProcessor = headCheckProcessor;
        this.syncService = syncService;
        this.pullRequestRepository = pullRequestRepository;
        this.checkRuns = checkRuns;
        this.checkRunsRecorder = checkRunsRecorder;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.status";
    }

    @Override
    protected Class<GitHubStatusEventDTO> payloadType() {
        return GitHubStatusEventDTO.class;
    }

    /**
     * The status is recorded in the short transaction. A status that ended has the commit's single runs read outside
     * it, when a pull request has that commit as its head. A commit status has no suite that completes,
     * so a success also needs a read of each pull request to confirm that all checks passed.
     */
    @Override
    protected void handlePayload(Event delivery, GitHubStatusEventDTO event, EventSteps attempt) {
        String sha = event.sha();
        CheckState state = GitHubHeadCheckProcessor.fromStatus(event.state());
        if (sha == null || state == null) {
            log.warn("Received status event with missing data: state={}", event.state());
            return;
        }
        ProcessingContext context = transactionTemplate.execute(status -> {
            ProcessingContext resolved =
                    contextFactory.forWebhookEvent(delivery, event).orElse(null);
            if (resolved == null || resolved.repository() == null) return null;
            if (attempt.claim("github.status.event")) headCheckProcessor.observe(sha, state, resolved);
            return resolved;
        });
        if (context == null || state == CheckState.PENDING) return;
        Repository repository = Objects.requireNonNull(context.repository());
        Long scopeId = context.scopeId();
        if (scopeId == null) return;
        var pulls = pullRequestRepository.findAllByRepository_IdAndHeadRefOid(repository.getId(), sha);
        if (pulls.isEmpty()) return;
        if (state == CheckState.SUCCESS) {
            for (var pull : pulls) {
                syncService.refreshPullRequest(scopeId, repository, pull.getNumber(), attempt);
            }
        }
        checkRuns.read(
                scopeId,
                repository.getNameWithOwner(),
                sha,
                runs -> checkRunsRecorder.observe(repository.getId(), runs, context, attempt));
    }
}
