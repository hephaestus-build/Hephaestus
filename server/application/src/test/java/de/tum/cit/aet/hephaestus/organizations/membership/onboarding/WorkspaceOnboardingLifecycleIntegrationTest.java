package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceOnboardingLifecycleIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private MembershipRepository members;

    @Autowired
    private AccountRepository choices;

    @Autowired
    private WorkspaceOnboardingSettingsRepository settings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountDirectoryService exports;

    @Autowired
    private WorkspaceOnboardingLifecycle lifecycle;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private ConnectionPeople connections;

    @Test
    void shouldExportOnlyOwnChoiceAndEraseOnlyTheRequestedAccountOrWorkspace() {
        var first =
                createWorkspace("privacy-first", "First", "first", AccountType.ORG, persistUser("privacy-owner-one"));
        var second = createWorkspace(
                "privacy-second", "Second", "second", AccountType.ORG, persistUser("privacy-owner-two"));
        long account = Objects.requireNonNull(
                accounts.save(new Account("Export subject")).getId());
        long other = Objects.requireNonNull(
                accounts.save(new Account("Other member")).getId());
        chose(account, AiChoice.NO_AI, null);
        chose(other, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        seen(first, account);
        seen(second, account);
        seen(first, other);
        seen(second, other);
        var policy = new WorkspaceOnboardingSettings();
        policy.setWorkspace(first);
        settings.save(policy);
        long tool = WorkspaceTestFixtures.retainedSource(Objects.requireNonNull(first.getId()));
        assertThat(require(first, tool)).isTrue();
        assertThat(require(first, tool)).as("nothing changed").isFalse();
        assertThat(connections.requiredLinks(first.getId())).containsExactly(tool);

        var exported = exports.choice(account);
        assertThat(exported).isNotNull();
        assertThat(exported.aiChoice()).isEqualTo("NO_AI");
        assertThat(exported.wordingVersion())
                .as("this choice is older than the record of its wording")
                .isNull();

        new TransactionTemplate(transactions).executeWithoutResult(status -> lifecycle.eraseAccount(account));
        assertThat(members.findById_AccountId(account)).isEmpty();
        assertThat(members.findByWorkspace_IdAndId_AccountId(first.getId(), account))
                .isEmpty();
        var otherExport = exports.choice(other);
        assertThat(otherExport).isNotNull();
        assertThat(otherExport.aiChoice()).isEqualTo("IN_HOUSE_ONLY");
        assertThat(otherExport.wordingVersion()).isEqualTo("2026-12-23");
        assertThat(members.findByWorkspace_IdAndId_AccountId(first.getId(), other))
                .isPresent();
        assertThat(settings.findByWorkspaceId(first.getId())).isPresent();

        purgeIdle(workspaceLifecycle, first.getWorkspaceSlug());
        assertThat(settings.findByWorkspaceId(first.getId())).isEmpty();
        assertThat(connections.requiredLinks(first.getId())).isEmpty();
        assertThat(members.findByWorkspace_IdAndId_AccountId(first.getId(), other))
                .isEmpty();
        assertThat(members.findByWorkspace_IdAndId_AccountId(second.getId(), other))
                .isPresent();
        // Purging a workspace never touches a member's account-level answer.
        assertThat(exports.choice(other)).isNotNull();
    }

    private boolean require(Workspace workspace, long connectionId) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions)
                .execute(status -> connections.requireLinks(workspace.getId(), List.of(connectionId))));
    }

    private void chose(long accountId, AiChoice choice, @Nullable String wording) {
        var row = accounts.findById(accountId).orElseThrow();
        row.setAiChoice(choice);
        row.setAiChoiceAt(Instant.now());
        row.setAiChoiceWording(wording);
        choices.save(row);
    }

    private void seen(Workspace workspace, long accountId) {
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), accountId));
        member.setOnboardingSeenRevision(0L);

        members.save(member);
    }
}
