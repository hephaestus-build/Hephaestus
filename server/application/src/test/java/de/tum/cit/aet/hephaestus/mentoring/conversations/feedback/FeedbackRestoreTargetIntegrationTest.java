package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import java.sql.Timestamp;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackRestoreTargetIntegrationTest extends AbstractFeedbackIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    @Autowired
    private RestoreCheckStore restoreChecks;

    @Autowired
    private ApplicationContext context;

    @ParameterizedTest
    @CsvSource({"GITHUB, true, github:5151#23", "GITLAB, true, gitlab:5151!23", "GITLAB, false, gitlab:5151#23"})
    void shouldSkipALaterCopyWhenTheCanonicalTargetWasRead(
            IdentityProviderType providerKind, boolean pullRequest, String providerTarget) {
        createReviewOn(mirrorWork(providerKind, pullRequest));
        var target = OrganizationJobs.workspace(workspace.getId())
                .call(() -> workEvidence.work(workspace.getId(), itemId))
                .orElseThrow();
        assertThat(target.target()).isEqualTo(providerTarget);
        assertThat(target.createdAt()).isEqualTo(AT);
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
            EarlierFeedback.queuePost(context, row, null);
            assertThat(outcome(lane + "1:POST")).isEqualTo("PENDING");

            restoreChecks.recordTargetRead(workspace.getId(), providerTarget, heldSince);
            jdbc.update("""
                    UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL
                     WHERE workspace_id = ? AND idempotency_key = ?
                    """, workspace.getId(), lane + "1:POST");
            EarlierFeedback.queuePost(context, row, null);

            assertThat(outcome(lane + "2:POST")).isNull();
            status.setRollbackOnly();
        });
    }

    private @Nullable String outcome(String key) {
        return jdbc.queryForObject("""
                SELECT restore_outcome FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?
                """, String.class, workspace.getId(), key);
    }
}
