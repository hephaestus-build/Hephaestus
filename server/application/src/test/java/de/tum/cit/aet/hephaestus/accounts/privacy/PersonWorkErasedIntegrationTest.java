package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
    private final Set<String> threads = new HashSet<>();

    @BeforeEach
    void setUpAPersonWhoWroteOnlyInSlack() {
        ProviderUser owner = persistUser("work-erased-owner");
        workspace = createWorkspace("work-erased", "Hephaestus", "work-erased-org", AccountType.ORG, owner);
        ProviderUser user = persistUser("work-erased-developer");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        developer = accountId(user);
        administrator =
                Objects.requireNonNull(persistOrganizationAdmin("Administrator").getId());
        long ws = Objects.requireNonNull(workspace.getId());
        long connection = WorkFixtures.active(ws, ThreadEvents.THREAD);
        var slack = new SlackThreadTestSupport(jdbc, connection);
        slack.seedChannel(ws, "T1", "C1", "ACTIVE");
        for (String ts : List.of("1795680900.000001", "1795680000.000000")) {
            threads.add(Looked.item(
                    slack.seedThread(ws, "C1", ts, ts, 1, "{" + developer + "}").itemId()));
            jdbc.update("""
                    INSERT INTO slack.message
                        (workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                    VALUES (?,?,'T1','C1',?,?,'Own message')
                    """, ws, connection, ts, developer);
        }
    }

    @Test
    void shouldNameTheWorkWhenAnAdministratorStartsAndResumesAnErasureAndWhenItsStepRuns() {
        UUID request = personData
                .preview(administrator, developer, List.of())
                .request()
                .getId();
        assertThat(named()).isEmpty();

        personData.requestErasure(request, administrator, false, false);
        assertThat(named()).contains(new Named(WROTE, threads));

        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);
        events.clear();
        personData.requestErasure(request, administrator, false, false);
        assertThat(named()).contains(new Named(WROTE, threads));

        events.clear();
        personData.run(request);
        assertThat(named()).contains(new Named(WROTE, threads));
    }

    @Test
    void shouldNameTheWorkWhenAPersonDeletesTheirOwnAccount() {
        deletions.requestDeletion(developer);

        assertThat(named()).contains(new Named(WROTE, threads));
    }

    private record Named(Instant since, Set<String> looked) {}

    private List<Named> named() {
        return events.of(PersonWorkErased.class, PersonWorkErased::workspaceId, workspace.getId()).stream()
                .map(event -> new Named(event.since(), event.looked()))
                .toList();
    }
}
