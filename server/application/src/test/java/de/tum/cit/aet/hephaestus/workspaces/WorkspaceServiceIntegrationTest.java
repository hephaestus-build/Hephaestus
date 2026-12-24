package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.RowTrigger;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.exception.InvalidWorkspaceSlugException;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private SourceConnections sources;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private PracticeService practiceService;

    @Autowired
    private JdbcTemplate jdbc;

    /** Only a taken slug is reported as one: any other refusal of the database keeps its cause. */
    @Test
    void shouldNotBlameTheSlugWhenTheDatabaseRefusesAnotherValue() {
        var transactions = new TransactionTemplate(transactionManager);

        String slug = Unique.slug("free-slug");

        assertThatThrownBy(() -> transactions.execute(status ->
                        workspaceService.createForInstallation(slug, "x".repeat(121), slug, AccountType.ORG, null)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(slug)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(WorkspaceSetup.AccountType.class)
    void shouldKeepInstallationsSeparateWhenTheProviderAccountIdentityIsUnproven(WorkspaceSetup.AccountType kind) {
        User formerAccount = persistUser("reused-personal-account");
        String login = formerAccount.getLogin();
        long installation = Unique.id();
        long installedAccount = Unique.id();
        Workspace existing = createWorkspace(
                "reused-personal-account",
                "Existing",
                login,
                kind == WorkspaceSetup.AccountType.USER ? AccountType.USER : AccountType.ORG,
                formerAccount);
        if (kind == WorkspaceSetup.AccountType.ORGANIZATION) {
            existing.setOrganizationId(organizationService
                    .upsertIdentity(
                            Unique.id(),
                            Unique.name("former-organization-name"),
                            Objects.requireNonNull(ensureGitHubProvider().getId()))
                    .getId());
            workspaceRepository.saveAndFlush(existing);
        }

        Workspace incoming = installationReported(installation, installedAccount, login, kind, null);

        assertThat(incoming.getId()).isNotEqualTo(existing.getId());
        assertThat(incoming.getWorkspaceSlug()).isNotEqualTo(existing.getWorkspaceSlug());
        assertThat(sources.findActive(existing.getId()).map(SourceConnection::installationId))
                .isEmpty();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        incoming.getId(), accountId(formerAccount)))
                .isEmpty();

        Workspace renamed = installationReported(
                installation, installedAccount, Unique.name("renamed-installed-account"), kind, null);
        assertThat(renamed.getId()).isEqualTo(incoming.getId());
    }

    @Test
    void shouldGrantInstallationOwnershipToTheProviderSubjectWhenAStoredLoginWasReassigned() {
        User formerLoginOwner = persistUser("reassigned-installation");
        long installedAccountId = Unique.id();

        Workspace workspace = installationReported(
                Unique.id(), installedAccountId, formerLoginOwner.getLogin(), WorkspaceSetup.AccountType.USER, null);

        var installedActor = userRepository
                .findByNativeIdAndProviderId(
                        installedAccountId,
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElseThrow();
        assertThat(installedActor.getId()).isNotEqualTo(formerLoginOwner.getId());
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(installedActor)))
                .hasValueSatisfying(member -> assertThat(member.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER));
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(formerLoginOwner)))
                .isEmpty();
    }

    @Test
    void shouldGiveAnErasedPersonsInstallationNoHumanOwnerAndKeepTheirTombstone() {
        long providerId = Objects.requireNonNull(ensureGitHubProvider().getId());
        User erasedOwner = persistUser("erased-installer-" + UUID.randomUUID());
        jdbc.update(
                "UPDATE \"user\" SET login='erased:'||id, name=NULL, email=NULL, avatar_url='', html_url='' WHERE id=?",
                erasedOwner.getId());
        databaseTestUtils.erase(providerId, Long.toString(erasedOwner.getNativeId()), null);
        // A person who holds the login the installation names now: an erased owner's stale login must not rename them.
        User loginHolder = persistUser("installed");
        String installedLogin = loginHolder.getLogin();

        Workspace workspace = installationReported(
                Unique.id(),
                erasedOwner.getNativeId(),
                installedLogin,
                WorkspaceSetup.AccountType.USER,
                "https://avatars.example.com/erased");

        assertThat(workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()))
                .as("no human owner")
                .noneMatch(member -> member.getRole() == Membership.WorkspaceRole.OWNER);
        assertThat(jdbc.queryForObject("""
                        SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                        FROM "user" WHERE id=?
                        """, Boolean.class, erasedOwner.getId())).isTrue();
        assertThat(userRepository.findById(Objects.requireNonNull(loginHolder.getId())))
                .get()
                .extracting(User::getLogin)
                .isEqualTo(installedLogin);
    }

    @Test
    void shouldRejectInvalidSlugWhenCallerBypassesDtoValidation() {
        assertThatThrownBy(
                        () -> workspaceService.createWorkspace("Acme Org", "Acme Org", "acme", AccountType.ORG, null))
                .isInstanceOf(InvalidWorkspaceSlugException.class);
    }

    @Test
    void createWorkspaceAssignsOwnerMembership() {
        User owner = persistUser("OwnerLogin");

        String slug = Unique.slug("acme-org");

        Workspace workspace =
                workspaceService.createWorkspace(slug, "Acme Org", "acme", AccountType.ORG, owner.getId());

        assertThat(workspace.getWorkspaceSlug()).isEqualTo(slug);
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(workspace.getAccountType()).isEqualTo(AccountType.ORG);

        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(owner))
                .orElseThrow();
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    void workspaceLifecycleTransitions() {
        User owner = persistUser("lifecycle-owner");
        Workspace workspace = createWorkspace("lifecycle", "Lifecycle", "lifecycle", AccountType.ORG, owner);

        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());
        Workspace suspended = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(suspended.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        workspaceLifecycleService.resumeWorkspace(workspace.getWorkspaceSlug());
        Workspace resumed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        workspaceLifecycleService.updateStatus(workspace.getWorkspaceSlug(), Workspace.WorkspaceStatus.SUSPENDED);
        Workspace patched = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(patched.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());
        Workspace purged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);

        assertThatThrownBy(() -> workspaceLifecycleService.resumeWorkspace(workspace.getWorkspaceSlug()))
                .isInstanceOf(WorkspaceLifecycleViolationException.class)
                .hasMessageContaining("purged");
    }

    @Test
    void patWorkspaceWithoutTokenIsPromoted() {
        User owner = persistUser("ls1intum-owner");
        String login = Unique.name("ls1intum");
        long installation = Unique.id();
        long organization = Unique.id();
        Workspace workspace = createWorkspace("ls1intum", "ls1intum", login, AccountType.ORG, owner);
        workspace.setOrganizationId(organizationService
                .upsertIdentity(
                        organization,
                        login,
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .getId());
        workspaceRepository.saveAndFlush(workspace);

        // No PAT Connection on the workspace — this mirrors the legacy
        // "PAT_ORG without token" shape the migration replaces. The lifecycle listener
        // should promote it cleanly to a GitHub App Connection.

        Workspace promoted =
                installationReported(installation, organization, login, WorkspaceSetup.AccountType.ORGANIZATION, null);

        // provider mode + installation id live on the Connection
        // registry now, not on Workspace.
        assertThat(promoted.getId()).isEqualTo(workspace.getId());
        assertThat(sources.findActive(promoted.getId(), IntegrationKind.GITHUB).map(SourceConnection::installationId))
                .contains(installation);
        assertThat(sources.hasToken(promoted.getId(), IntegrationKind.GITHUB))
                .as("App-mode Connections do not store a bearer credential blob")
                .isFalse();
        assertThat(promoted.getPracticeCatalogInstalledAt())
                .as("a workspace that exists already keeps the practices it has")
                .isNull();
    }

    @Test
    void shouldCreateAnInstallationsWorkspaceWithThePracticesOnceAndOnTheNextTryAfterAFailedCopy() {
        ensureGitHubProvider();
        long installation = Unique.id();
        long organization = Unique.id();
        String login = Unique.name("installed-practices");
        Supplier<Workspace> event = () ->
                installationReported(installation, organization, login, WorkspaceSetup.AccountType.ORGANIZATION, null);

        try (var _ = RowTrigger.refusingPracticesOf(login)) {
            assertThatThrownBy(event::get)
                    .rootCause()
                    .isInstanceOf(SQLException.class)
                    .hasMessageStartingWith("ERROR: refused by a test");
        }
        assertThat(workspaceRepository.findAllByAccountLoginIgnoreCase(login))
                .as("nothing is left of the first try")
                .isEmpty();

        Workspace created = event.get();
        assertThat(created.getWorkspaceSlug()).isEqualTo(login);
        assertThat(practices(created)).isNotEmpty();

        // An admin removes a practice of the catalog. A later event of the installation does not bring it back.
        List<String> before = practices(created);
        practiceService.deletePractice(WorkspaceContext.fromWorkspace(created, null, null), before.getFirst());
        assertThat(event.get().getId()).isEqualTo(created.getId());
        assertThat(practices(created)).isEqualTo(before.subList(1, before.size()));
        assertThat(workspaceRepository.findAllByAccountLoginIgnoreCase(login)).hasSize(1);
    }

    private List<String> practices(Workspace workspace) {
        return jdbc
                .queryForList(
                        "SELECT slug FROM practice WHERE workspace_id = ? ORDER BY slug",
                        String.class,
                        workspace.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** An optional caller catches a refused identity and still commits its own work (#6185). */
    @Test
    void shouldLeaveTheCallersTransactionCommittableWhenItCatchesARefusedIdentity() {
        User erased = persistUser("refused-" + UUID.randomUUID());
        databaseTestUtils.erase(erased.getProviderId(), Long.toString(erased.getNativeId()), null);

        Boolean committable = new TransactionTemplate(transactionManager).execute(status -> {
            assertThatThrownBy(
                            () -> workspaceMembershipService.accountIdForUser(Objects.requireNonNull(erased.getId())))
                    .isInstanceOf(HumanAccountRefusedException.class);
            return !status.isRollbackOnly();
        });

        assertThat(committable)
                .as("the refusal does not mark the caller's transaction rollback-only")
                .isTrue();
    }
}
