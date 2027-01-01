package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRemoval;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InvalidWorkspaceSlugException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
    private CatalogOriginPresenter presenter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private ConnectionStatus connectionStatus;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private PracticeService practiceService;

    @Autowired
    private PracticeRemoval practiceRemoval;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** Only a taken slug is reported as one: any other refusal of the database keeps its cause. */
    @Test
    void shouldNotBlameTheSlugWhenTheDatabaseRefusesAnotherValue() {
        var transactions = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transactions.execute(status -> workspaceService.createForAccount(
                        "free-slug", "x".repeat(121), "free-slug", AccountType.ORG, null)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(workspaceRepository.findByWorkspaceSlug("free-slug")).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(GitHubAccountType.class)
    void shouldKeepInstallationsSeparateWhenTheProviderAccountIdentityIsUnproven(GitHubAccountType kind) {
        ProviderUser formerAccount = persistUser("reused-personal-account");
        Workspace existing = createWorkspace(
                "reused-personal-account",
                "Existing",
                "reused-personal-account",
                kind == GitHubAccountType.USER ? AccountType.USER : AccountType.ORG,
                formerAccount);
        if (kind == GitHubAccountType.ORGANIZATION) {
            workspaceRepository.saveAndFlush(existing);
            WorkspaceTestFixtures.linkOrganization(
                    existing,
                    organizationService
                            .upsertIdentity(
                                    998880L,
                                    "former-organization-name",
                                    Objects.requireNonNull(
                                            ensureGitHubProvider().getId()))
                            .getId());
        }

        Workspace incoming = workspaceWithInstallation(998881L, 998882L, "reused-personal-account", kind, null);

        assertThat(incoming.getId()).isNotEqualTo(existing.getId());
        assertThat(incoming.getWorkspaceSlug()).isNotEqualTo(existing.getWorkspaceSlug());
        assertThat(sources.findActive(existing.getId()).flatMap(InstallationFacts::installationOf))
                .isEmpty();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        incoming.getId(), accountId(formerAccount)))
                .isEmpty();

        Workspace renamed = connectInstallation(incoming, 998881L, 998882L, "renamed-installed-account", kind, null);
        assertThat(renamed.getId()).isEqualTo(incoming.getId());
    }

    @Test
    void shouldKeepTheWorkspaceOwnerWhenAnInstallationLoginWasReassigned() {
        var former = persistUser("reassigned-installation");
        var owner = persistUserWithAccount("workspace-owner");
        var workspace = createWorkspace("first", "First", "reassigned-installation", AccountType.USER, owner);
        connectInstallation(workspace, 998878L, 998877L, "reassigned-installation", GitHubAccountType.USER, null);
        assertThat(ownerOf(workspace)).isEqualTo(accountId(owner));
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(former)))
                .isEmpty();
    }

    @Test
    void shouldRefuseAnErasedPersonsInstallationAndKeepTheirTombstone() {
        long serverId = Objects.requireNonNull(ensureGitHubProvider().getId());
        ProviderUser erasedOwner = persistUser("erased-installer-" + UUID.randomUUID());
        jdbc.update(
                "UPDATE provider_user SET login='erased:'||id, name=NULL, email=NULL, avatar_url='', html_url='' WHERE id=?",
                erasedOwner.getId());
        databaseTestUtils.erase(serverId, Long.toString(erasedOwner.getNativeId()), null);
        // A person who holds the login the installation names now: an erased owner's stale login must not rename them.
        String installedLogin = "installed-" + UUID.randomUUID();
        ProviderUser loginHolder = persistUser(installedLogin);

        assertThatThrownBy(() -> workspaceWithInstallation(
                        998893L,
                        erasedOwner.getNativeId(),
                        installedLogin,
                        GitHubAccountType.USER,
                        "https://avatars.example.com/erased"))
                .isInstanceOf(ConnectRefusedException.class);

        assertThat(jdbc.queryForObject("""
                        SELECT login='erased:'||id::text AND name IS NULL AND email IS NULL AND avatar_url='' AND html_url=''
                        FROM provider_user WHERE id=?
                        """, Boolean.class, erasedOwner.getId())).isTrue();
        assertThat(userRepository.findById(Objects.requireNonNull(loginHolder.getId())))
                .get()
                .extracting(ProviderUser::getLogin)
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
        ProviderUser owner = persistUser("OwnerLogin");

        Workspace workspace =
                workspaceService.createWorkspace("acme-org", "Acme Org", "acme", AccountType.ORG, owner.getId());

        assertThat(workspace.getWorkspaceSlug()).isEqualTo("acme-org");
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(workspace.getAccountType()).isEqualTo(AccountType.ORG);

        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(owner))
                .orElseThrow();
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    void workspaceLifecycleTransitions() {
        ProviderUser owner = persistUser("lifecycle-owner");
        Workspace workspace = createWorkspace("lifecycle", "Lifecycle", "lifecycle", AccountType.ORG, owner);

        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());
        Workspace suspended = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(suspended.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        workspaceLifecycleService.resumeWorkspace(workspace.getWorkspaceSlug());
        Workspace resumed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        purgeIdle(workspaceLifecycleService, workspace.getWorkspaceSlug());
        Workspace purged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);

        assertThatThrownBy(() -> workspaceLifecycleService.resumeWorkspace(workspace.getWorkspaceSlug()))
                .isInstanceOf(WorkspaceLifecycleViolationException.class)
                .hasMessageContaining("purged");
    }

    @Test
    void shouldConnectAnExistingWorkspaceWithoutChangingItsPractices() {
        ProviderUser owner = persistUserWithAccount("ls1intum-owner");
        Workspace workspace = createWorkspace("ls1intum", "ls1intum", "ls1intum", AccountType.ORG, owner);
        workspaceRepository.saveAndFlush(workspace);
        keepEarlierOrganization(
                workspace,
                organizationService
                        .upsertIdentity(
                                95711018L,
                                "ls1intum",
                                Objects.requireNonNull(ensureGitHubProvider().getId()))
                        .getId(),
                95711018L,
                "ls1intum");

        Workspace promoted =
                connectInstallation(workspace, 95711017L, 95711018L, "ls1intum", GitHubAccountType.ORGANIZATION, null);
        assertThat(promoted.getId()).isEqualTo(workspace.getId());
        assertThat(sources.findActive(promoted.getId(), IntegrationKind.GITHUB)
                        .flatMap(InstallationFacts::installationOf))
                .contains(95711017L);
        assertThat(connectionStatus.hasToken(promoted.getId(), IntegrationKind.GITHUB))
                .as("App-mode Connections do not store a bearer credential blob")
                .isFalse();
        assertThat(PracticeSettingsFixtures.catalogInstallations(promoted.getId()))
                .as("a workspace that exists already keeps the practices it has")
                .containsOnlyNulls();
    }

    @Test
    void shouldCopyPracticesOnceOnCreationAndKeepChangesWhenConnecting() {
        var owner = persistUserWithAccount("practice-owner");
        String login = "installed-practices";
        Supplier<Workspace> create =
                () -> workspaceService.createWorkspace(login, login, login, AccountType.ORG, owner.getId());

        databaseTestUtils.withFailingCatalogCopy(
                () -> assertThatThrownBy(create::get).isInstanceOf(InvalidInputException.class));
        assertThat(workspaceRepository.findAllByAccountLoginIgnoreCase(login))
                .as("nothing is left of the first try")
                .isEmpty();

        Workspace created = create.get();
        assertThat(created.getWorkspaceSlug()).isEqualTo(login);
        assertThat(practices(created)).isNotEmpty();
        var installed = PracticeSettingsFixtures.catalogInstallations(created.getId());
        assertThat(installed).singleElement().isNotNull();

        // An admin removes a practice of the catalog. Connecting an installation does not bring it back.
        List<String> before = practices(created);
        var ctx = WorkspaceContext.fromWorkspace(created, null, null);
        var read = presenter.present(ctx.id(), practiceService.getPractice(ctx, before.getFirst()));
        practiceRemoval.deletePractice(ctx, before.getFirst(), EntityTagPrecondition.parse(read.etag()));
        connectInstallation(created, 998894L, 998895L, login, GitHubAccountType.ORGANIZATION, null);
        assertThat(practices(created)).isEqualTo(before.subList(1, before.size()));
        assertThat(PracticeSettingsFixtures.catalogInstallations(created.getId()))
                .isEqualTo(installed);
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
        ProviderUser erased = persistUser("refused-" + UUID.randomUUID());
        databaseTestUtils.erase(erased.getServerId(), Long.toString(erased.getNativeId()), null);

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
