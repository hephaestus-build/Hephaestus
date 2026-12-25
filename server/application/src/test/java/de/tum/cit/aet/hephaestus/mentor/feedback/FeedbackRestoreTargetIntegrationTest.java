package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackRestoreTargetIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ItemIndexService itemIndex;

    @Autowired
    private WorkRestoreTarget targets;

    @Autowired
    private RestoreCheckStore restoreChecks;

    @ParameterizedTest
    @CsvSource({"GITHUB, true, github:%d#23", "GITLAB, true, gitlab:%d!23", "GITLAB, false, gitlab:%d#23"})
    void shouldSkipALaterCopyWhenTheCanonicalTargetWasRead(
            IdentityProviderType providerKind, boolean pullRequest, String targetOfRepository) {
        long repositoryId = Unique.id();
        String providerTarget = targetOfRepository.formatted(repositoryId);
        createReviewOn(mirrorWork(providerKind, pullRequest, repositoryId));
        var target = targets.restoreTarget(workspace.getId(), itemId).orElseThrow();
        assertThat(target.providerTarget()).isEqualTo(providerTarget);
        assertThat(target.targetCreatedAt()).isEqualTo(AT);
        UUID feedbackId =
                piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null).getId();
        String lane = FeedbackSendQueue.lane(feedbackId) + ":"
                + new WorkCopyDelivery(workspace.getId(), providerTarget, developerId).lane() + ":w";
        var heldSince = AT.plusSeconds(5);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                     VALUES (1, ?, clock_timestamp(), '{}')
                ON CONFLICT (id) DO UPDATE SET held_since = excluded.held_since,
                     lifted_at = excluded.lifted_at, lift_counts = excluded.lift_counts
                """, Timestamp.from(heldSince));
            var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspace.getId())
                    .orElseThrow();
            sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);
            assertThat(outcome(lane + "1:POST")).isEqualTo("PENDING");

            restoreChecks.recordTargetRead(workspace.getId(), providerTarget, heldSince);
            jdbc.update("""
                    UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL
                     WHERE workspace_id = ? AND idempotency_key = ?
                    """, workspace.getId(), lane + "1:POST");
            sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);

            assertThat(outcome(lane + "2:POST")).isNull();
            status.setRollbackOnly();
        });
    }

    private @Nullable String outcome(String key) {
        return jdbc.queryForObject("""
                SELECT restore_outcome FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?
                """, String.class, workspace.getId(), key);
    }

    private long mirrorWork(IdentityProviderType providerKind, boolean pullRequest, long repositoryId) {
        var provider = providerKind == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider();
        connectActivitySource(workspace, provider);
        var repository = new Repository();
        repository.setNativeId(repositoryId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("restore");
        repository.setNameWithOwner(Unique.name("feedback-org/restore"));
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setPushedAt(AT);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        var stored = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(
                WorkspaceTestFixtures.repositoryMonitor(workspace, stored.getNameWithOwner(), repositoryId));

        Issue work = pullRequest ? new PullRequest() : new Issue();
        work.setNativeId(Unique.id());
        work.setProviderId(Objects.requireNonNull(provider.getId()));
        work.setRepository(stored);
        work.setTitle("Work restored from the mirror");
        work.setNumber(23);
        work.setState(Issue.State.OPEN);
        work.setCommentsCount(0);
        work.setCreatedAt(AT);
        var storedWork = issues.saveAndFlush(work);
        var holder = itemIndex.upsert(
                new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, stored.getId(), null, null));
        return itemIndex
                .upsert(new ItemRegistration(
                        workspace.getId(),
                        pullRequest ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.ISSUE,
                        storedWork.getId(),
                        holder.itemId(),
                        null))
                .itemId();
    }
}
