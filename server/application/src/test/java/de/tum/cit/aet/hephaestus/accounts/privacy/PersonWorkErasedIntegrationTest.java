package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Each way to start an erasure names the work of the person to the sessions at once, before any step deletes it. */
class PersonWorkErasedIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Instant WROTE = Instant.ofEpochSecond(1_795_680_000L);

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountDeletionAdmission deletions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private SharedEventRecorder events;

    private Workspace workspace;
    private long developer;
    private long administrator;

    @BeforeEach
    void setUpAPersonWhoWroteOnlyInSlack() {
        ProviderUser owner = persistUser("work-erased-owner");
        workspace = createWorkspace("work-erased", "Hephaestus", "work-erased-org", AccountType.ORG, owner);
        ProviderUser user = persistUser("work-erased-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        developer = accountId(user);
        administrator =
                Objects.requireNonNull(persistOrganizationAdmin("Administrator").getId());
        for (String ts : List.of("1795680900.000001", "1795680000.000000"))
            jdbc.update("""
                    INSERT INTO slack.message (workspace_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                    VALUES (?,'T1','C1',?,?,'Own message')
                    """, workspace.getId(), ts, developer);
    }

    @Test
    void shouldNameTheWorkWhenAnAdministratorStartsAndResumesAnErasureAndWhenItsStepRuns() {
        UUID request = personData
                .preview(administrator, developer, List.of())
                .request()
                .getId();
        assertThat(named()).isEmpty();

        personData.requestErasure(request, administrator, false, false);
        assertThat(named()).contains(WROTE);

        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);
        events.clear();
        personData.requestErasure(request, administrator, false, false);
        assertThat(named()).contains(WROTE);

        events.clear();
        personData.run(request);
        assertThat(named()).contains(WROTE);
    }

    @Test
    void shouldNameTheWorkWhenAPersonDeletesTheirOwnAccount() {
        deletions.requestDeletion(developer);

        assertThat(named()).contains(WROTE);
    }

    private List<Instant> named() {
        return events.of(PersonWorkErased.class, PersonWorkErased::workspaceId, workspace.getId()).stream()
                .map(PersonWorkErased::since)
                .toList();
    }
}
