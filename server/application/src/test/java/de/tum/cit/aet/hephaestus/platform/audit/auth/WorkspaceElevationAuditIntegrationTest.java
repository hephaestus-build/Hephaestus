package de.tum.cit.aet.hephaestus.platform.audit.auth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WorkspaceElevationAuditIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AuditLog auditLog;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AuthEventRepository events;

    @Test
    void shouldRecordANewAccessWindowWhenDatabaseCleanupCreatesDifferentAccountsAndWorkspaces() {
        databaseTestUtils.cleanDatabase();
        long firstAccount = Objects.requireNonNull(
                accounts.save(new Account("First administrator")).getId());
        long firstWorkspace = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("first-window"))
                .getId());
        auditLog.elevatedAccess(firstAccount, firstWorkspace);
        assertThat(events.findByAccountSince(firstAccount, Instant.EPOCH)).hasSize(1);

        databaseTestUtils.cleanDatabase();
        long secondAccount = Objects.requireNonNull(
                accounts.save(new Account("Second administrator")).getId());
        long secondWorkspace = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("second-window"))
                .getId());
        assertThat(secondAccount).isNotEqualTo(firstAccount);
        assertThat(secondWorkspace).isNotEqualTo(firstWorkspace);
        auditLog.elevatedAccess(secondAccount, secondWorkspace);
        auditLog.elevatedAccess(secondAccount, secondWorkspace);

        assertThat(events.findByAccountSince(secondAccount, Instant.EPOCH))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getEventType()).isEqualTo(AuthEvent.EventType.WORKSPACE_ELEVATION);
                    assertThat(event.getWorkspaceId()).isEqualTo(secondWorkspace);
                });
    }
}
