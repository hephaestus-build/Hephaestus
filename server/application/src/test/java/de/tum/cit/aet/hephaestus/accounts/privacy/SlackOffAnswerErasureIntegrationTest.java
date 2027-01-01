package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractSlackAndOutlineOffIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/** An unconfirmed reply belongs in the erasure even if the Slack integration is now off. */
class SlackOffAnswerErasureIntegrationTest extends AbstractSlackAndOutlineOffIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Test
    void shouldWaitForTheAnswerAndThenListItAndFinishOnlyAfterTheAdministratorResolvesIt() {
        ProviderUser owner = persistUser("slack-off-owner");
        var workspace = createWorkspace("slack-off", "Hephaestus", "slack-off-org", AccountType.ORG, owner);
        ProviderUser user = persistUser("testuser");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long developer = accountId(user);
        var admin = new Account("Administrator");
        admin.setOrganizationAdmin(true);
        long administrator =
                Objects.requireNonNull(accountRepository.saveAndFlush(admin).getId());
        var installed =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T0OFF", "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(installed, ConnectionState.ACTIVE);
        long connection =
                Objects.requireNonNull(connections.saveAndFlush(installed).getId());
        UUID answer = UUID.randomUUID();
        SlackAnswerRows.sending(
                jdbc, workspace.getId(), developer, connection, "D0OFF", "1700000000.000001", answer, Duration.ZERO);
        UUID request = personData
                .preview(administrator, developer, List.of())
                .request()
                .getId();
        personData.requestErasure(request, administrator, false, false);

        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(personData.get(request).request().getWaitingFor())
                .isEqualTo(PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION);

        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                rows -> assertThat(rows.update("""
                        UPDATE personal_message_delivery SET updated_at=now()-interval '25 hours'
                        WHERE workspace_id=? AND account_id=? AND message_id=? AND state='sending'
                        """, workspace.getId(), developer, answer))
                        .isOne());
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
