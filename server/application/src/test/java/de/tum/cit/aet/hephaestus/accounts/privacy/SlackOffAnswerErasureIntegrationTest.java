package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractSlackAndOutlineOffIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * An erasure while Slack is off for the instance, and one answer to the person whose send never ended. Only its action
 * says that Slack can have it.
 */
class SlackOffAnswerErasureIntegrationTest extends AbstractSlackAndOutlineOffIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldWaitForTheAnswerAndThenListItAndFinishOnlyAfterTheAdministratorResolvesIt() {
        User owner = persistUser("slack-off-owner");
        var workspace = createWorkspace("slack-off", "Hephaestus", "slack-off-org", AccountType.ORG, owner);
        User user = persistUser("slack-off-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long developer = accountId(user);
        long administrator =
                Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
        UUID answer = UUID.randomUUID();
        String key = "slack_notice:" + workspace.getId() + ":T0OFF:D0OFF:1700000000.000001:mentor:" + developer + ":1:"
                + developer + "/1";
        jdbc.update("""
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                    subject_account_id,attempts,max_attempts,lease_epoch,leased_until,write_started_at,next_attempt_at,
                    created_at,updated_at,wanted,seen)
                VALUES (?,?,'SLACK_NOTICE',?,?,'v0:'||gen_random_uuid(),'EXECUTING',
                    '{"channelId":"D0OFF","messageTs":"1700000000.000001","mentor":{"team":"T0OFF"}}'::jsonb,?,1,8,1,
                    now()+interval '1 hour',now(),now(),now(),now(),'PRESENT','UNKNOWN')
                """, answer, workspace.getId(), key, key, developer);
        UUID request = personData
                .preview(administrator, developer, List.of())
                .request()
                .getId();
        personData.requestErasure(request, administrator, false, false);

        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);

        transactions.executeWithoutResult(_ -> {
            // The database keeps the time at which an action was admitted.
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update("UPDATE agent_action SET created_at=now()-interval '25 hours' WHERE id=?", answer);
        });
        personData.run(request);

        var stopped = personData.get(request);
        assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(stopped.copies())
                .containsExactly(new ListedCopy(
                        workspace.getId(),
                        SlackReplyDeletion.possible("T0OFF", "D0OFF", "1700000000.000001"),
                        CopyHandler.ADMINISTRATOR));
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, false, true);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }
}
