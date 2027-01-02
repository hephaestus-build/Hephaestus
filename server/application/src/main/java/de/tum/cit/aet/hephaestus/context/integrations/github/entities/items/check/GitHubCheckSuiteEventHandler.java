package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.dto.GitHubCheckSuiteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Handles GitHub {@code check_suite} webhook events. */
@Component
public class GitHubCheckSuiteEventHandler extends WorkEventHandling<GitHubCheckSuiteEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubCheckSuiteEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubHeadCheckProcessor headCheckProcessor;
    private final GitHubPullRequestSyncService syncService;
    private final PullRequestRepository pullRequestRepository;
    private final GitHubCommitCheckRuns checkRuns;
    private final HeadCheckRunsRecorder checkRunsRecorder;
    private final TransactionTemplate transactionTemplate;
    private final GitHubApp ownApp;

    public GitHubCheckSuiteEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubHeadCheckProcessor headCheckProcessor,
            GitHubPullRequestSyncService syncService,
            PullRequestRepository pullRequestRepository,
            GitHubCommitCheckRuns checkRuns,
            HeadCheckRunsRecorder checkRunsRecorder,
            GitHubApp ownApp,
            TransactionTemplate transactionTemplate) {
        this.contextFactory = contextFactory;
        this.headCheckProcessor = headCheckProcessor;
        this.syncService = syncService;
        this.pullRequestRepository = pullRequestRepository;
        this.checkRuns = checkRuns;
        this.checkRunsRecorder = checkRunsRecorder;
        this.transactionTemplate = transactionTemplate;
        this.ownApp = ownApp;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.check_suite";
    }

    @Override
    protected Class<GitHubCheckSuiteEventDTO> payloadType() {
        return GitHubCheckSuiteEventDTO.class;
    }

    /**
     * The suite's verdict is recorded in the short transaction; a completed suite, whatever it
     * concluded, then has every pull request on that head read again outside it, so GitHub's own
     * rollup over all suites replaces the single suite's word within seconds. The head's single
     * runs are read once for all of them, and stored in a transaction of their own.
     */
    @Override
    protected void handlePayload(Event delivery, GitHubCheckSuiteEventDTO event, EventSteps attempt) {
        Observed observed =
                transactionTemplate.execute(status -> handleEventAndReturnObserved(delivery, event, attempt));
        if (observed == null || event.actionType() != GitHubEventAction.CheckSuite.COMPLETED) {
            return;
        }
        for (int number : observed.pullRequestNumbers()) {
            syncService.refreshPullRequest(observed.context().scopeId(), observed.repository(), number, attempt);
        }
        Long scopeId = observed.context().scopeId();
        if (scopeId != null && !observed.pullRequestNumbers().isEmpty()) {
            checkRuns.read(
                    scopeId,
                    observed.repository().getNameWithOwner(),
                    observed.sha(),
                    runs -> checkRunsRecorder.observe(
                            observed.repository().getId(), runs, observed.context(), attempt));
        }
    }

    private record Observed(
            ProcessingContext context, Repository repository, String sha, List<Integer> pullRequestNumbers) {}

    private @Nullable Observed handleEventAndReturnObserved(
            Event delivery, GitHubCheckSuiteEventDTO event, EventSteps attempt) {
        var suite = event.checkSuite();
        if (suite == null || suite.headSha() == null) {
            log.warn("Received check_suite event with missing data: action={}", event.action());
            return null;
        }
        // Hephaestus's own check run follows the review; it says nothing about the work.
        var app = suite.app();
        Long appId = app == null ? null : app.id();
        if (appId != null && appId == ownApp.appId()) {
            log.debug("Skipped check_suite event: reason=ownApp, action={}", event.action());
            return null;
        }
        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        Repository repository = context == null ? null : context.repository();
        if (context == null || repository == null) {
            return null;
        }
        // A suite that ended neutral, skipped or stale says nothing about the head, but it may be the last to end:
        // the head's runs are read after it all the same.
        CheckState state = GitHubHeadCheckProcessor.fromCheckSuite(suite.status(), suite.conclusion());
        if (state != null && attempt.claim("github.check_suite.event"))
            headCheckProcessor.observe(suite.headSha(), state, context);
        List<Integer> numbers =
                pullRequestRepository.findAllByRepository_IdAndHeadRefOid(repository.getId(), suite.headSha()).stream()
                        .map(PullRequest::getNumber)
                        .toList();
        return new Observed(context, repository, suite.headSha(), numbers);
    }
}
