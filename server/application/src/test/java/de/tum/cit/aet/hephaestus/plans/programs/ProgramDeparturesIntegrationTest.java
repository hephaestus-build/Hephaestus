package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MembershipEndedEvent;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Two people whom a program names leave its workspace, and one stays. */
class ProgramDeparturesIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements IdempotentListenerIntegrationTest<ProgramDepartures, MembershipEndedEvent> {
    @Autowired
    private ProgramDepartures listener;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    /** Reads and writes past row-level security, which hides the rows of a program from an unbound role. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Override
    public Events<MembershipEndedEvent> newEvents() {
        long workspace = program();
        long ada = named(workspace, "Ada Lovelace", "AUDIENCE", "CONTACT");
        long ina = named(workspace, "Ina Instructor", "AUDIENCE", "PUBLISHER");
        named(workspace, "Bo Hidden", "AUDIENCE");
        return new Events<>(new MembershipEndedEvent(workspace, ada), new MembershipEndedEvent(workspace, ina));
    }

    @Override
    public void deliver(MembershipEndedEvent event) {
        transactions.executeWithoutResult(status -> listener.onDeparture(event));
    }

    @Override
    public Object stateAfter(Events<MembershipEndedEvent> events) {
        return owner.queryForList(
                "SELECT p.role, a.display_name FROM plan_program_person p JOIN account a ON a.id = p.account_id"
                        + " WHERE p.workspace_id = ? ORDER BY p.role, a.display_name",
                events.first().workspaceId());
    }

    private long program() {
        long workspace = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("departures-" + UUID.randomUUID()))
                .getId());
        owner.update(
                "INSERT INTO plan_program (id, workspace_id, draft, revision, audience, created_at, updated_at)"
                        + " VALUES (?, ?, '{}', 1, 'NAMED_PEOPLE', now(), now())",
                UUID.randomUUID(),
                workspace);
        return workspace;
    }

    private long named(long workspace, String name, String... roles) {
        long account = Objects.requireNonNull(persistAccount(name).getId());
        for (String role : List.of(roles)) {
            owner.update(
                    "INSERT INTO plan_program_person (program_id, role, account_id, workspace_id, created_at)"
                            + " SELECT id, ?, ?, workspace_id, now() FROM plan_program WHERE workspace_id = ?",
                    role,
                    account,
                    workspace);
        }
        return account;
    }
}
