package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.AccountPreferencesQueryAdapter;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.StoredPersonDataRequest;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.EmergencyVisits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class AccountMembershipQueryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AccountMembershipQuery query;

    @Autowired
    private MemberLocks memberLocks;

    @Autowired
    private AccountMembershipWorkspaces membershipWorkspaces;

    @Autowired
    private AccountPreferencesQueryAdapter preferences;

    @Autowired
    private MembershipPageQuery roster;

    @Autowired
    private WorkspaceMemberships workspaceMemberships;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private PracticeReviewCoverageService coverage;

    @Autowired
    ReviewSettingsService reviewSettings;

    @Autowired
    private MembershipReviewSelection selections;

    @Autowired
    private MemberReviewScope memberScope;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldAuthorizeOnlyActiveVisibleMembersInTheRequestedWorkspace() {
        var account = accounts.saveAndFlush(Account.unclaimed("History member"));
        var member = membership(account, "history-membership");
        long workspaceId = member.getWorkspace().getId();
        long accountId = Objects.requireNonNull(account.getId());
        assertThat(query.isActiveVisibleMember(workspaceId, accountId)).isTrue();
        assertThat(query.isActiveVisibleMember(workspaceId + 1, accountId)).isFalse();
        member.setHidden(true);
        memberships.flush();
        assertThat(query.isActiveVisibleMember(workspaceId, accountId)).isFalse();
        member.setHidden(false);
        member.setLeftAt(Instant.now());
        memberships.flush();
        assertThat(query.isActiveVisibleMember(workspaceId, accountId)).isFalse();
        member.setLeftAt(null);
        account.claim();
        accounts.flush();
        assertThat(query.isActiveVisibleMember(workspaceId, accountId)).isTrue();
        account.block();
        accounts.flush();
        assertThat(query.isActiveVisibleMember(workspaceId, accountId)).isFalse();
    }

    @Test
    void shouldApplyExactErasureSuppressionToBothEligibilityReaders() {
        var erased = accounts.saveAndFlush(new Account("Erased identity"));
        var member = membership(erased, "suppressed-eligibility");
        var visible = accounts.saveAndFlush(new Account("Public visibility only"));
        addMember(member.getWorkspace(), visible, Membership.WorkspaceRole.MEMBER, null);
        var foreign = accounts.saveAndFlush(new Account("Different provider origin"));
        addMember(member.getWorkspace(), foreign, Membership.WorkspaceRole.MEMBER, null);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var alias = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com/")
                .orElseThrow();
        assertThat(alias.getId()).isEqualTo(provider.getId());
        var other =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://git.example.org"));
        for (var account : List.of(erased, visible, foreign)) {
            var identity = new Identity();
            identity.setAccount(account);
            identity.setServerId(Objects.requireNonNull(account.equals(foreign) ? other.getId() : provider.getId()));
            identity.setProviderUserKey(account.equals(visible) ? "visible-key" : "erased-key");
            identities.saveAndFlush(identity);
        }
        // Erasing through the alias must also restrict the provider row that the account identity names.
        var request = new StoredPersonDataRequest();
        entityManager.persist(request);
        entityManager.flush();
        var subject = new PersonIdentity(Objects.requireNonNull(alias.getId()), "erased-key", null);
        removals.holdForErasure(List.of(subject));
        suppression.suppress(
                new PersonScope(null, List.of(subject), List.of()), request.getId(), false, false, List.of());
        assertThat(removals.isRemoved(Objects.requireNonNull(provider.getId()), "erased-key", null))
                .isTrue();
        List<Long> ids = List.of(
                Objects.requireNonNull(erased.getId()),
                Objects.requireNonNull(visible.getId()),
                Objects.requireNonNull(foreign.getId()));
        assertThat(selections.eligibleAccountIds(member.getWorkspace().getId(), ids))
                .containsExactlyInAnyOrder(visible.getId(), foreign.getId());
        assertThat(coverage.eligibleAccountIds(member.getWorkspace().getId()))
                .containsExactlyInAnyOrder(visible.getId(), foreign.getId());
    }

    @Test
    void shouldMarkAndCountTheSamePeopleInScopeWhicheverPeopleScopeIsSaved() {
        var first = accounts.saveAndFlush(new Account("Scope first"));
        var member = membership(first, "people-scope-fact");
        var workspace = member.getWorkspace();
        var second = accounts.saveAndFlush(new Account("Scope second"));
        addMember(workspace, second, Membership.WorkspaceRole.MEMBER, null);
        long firstId = Objects.requireNonNull(first.getId());
        long secondId = Objects.requireNonNull(second.getId());
        var ids = List.of(firstId, secondId);

        // Saving all eligible members clears every selection flag, and every eligible member stays in scope.
        var all = ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.reviewWorkspace(workspace),
                new WorkspaceReviewScope(ReviewScopeMode.ALL, ReviewScopeMode.ALL, List.of(), List.of()));
        assertThat(memberships.findSelectedAccountIds(workspace.getId())).isEmpty();
        assertThat(inScope(workspace, ids)).containsExactlyInAnyOrder(firstId, secondId);
        assertThat(WorkFixtures.inWorkspace(all.id(), () -> coverage.summary(all, 0))
                        .selectedPeople())
                .isEqualTo(2);

        var selected = ReviewSettingsFixtures.replace(
                reviewSettings,
                all,
                new WorkspaceReviewScope(ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of(secondId)));
        assertThat(inScope(workspace, ids)).containsExactly(secondId);
        assertThat(WorkFixtures.inWorkspace(selected.id(), () -> coverage.summary(selected, 0))
                        .selectedPeople())
                .isEqualTo(1);

        // A selected member whom the scope can no longer hold is out of scope on both pages, though still selected.
        var hidden = memberships
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), secondId)
                .orElseThrow();
        hidden.setHidden(true);
        memberships.flush();
        assertThat(memberships.findSelectedAccountIds(workspace.getId())).containsExactly(secondId);
        assertThat(inScope(workspace, ids)).isEmpty();
        assertThat(WorkFixtures.inWorkspace(selected.id(), () -> coverage.summary(selected, 0))
                        .selectedPeople())
                .isZero();
    }

    private Set<Long> inScope(Workspace workspace, List<Long> ids) {
        return memberScope.admittedAccountIds(
                workspace.getId(), selections.selectableAccountIds(workspace.getId(), ids));
    }

    @Test
    void shouldKeepLoadedSelectionCurrentWhenReviewScopeIsReplaced() {
        var account = accounts.saveAndFlush(new Account("Selection cache"));
        var member = membership(account, "selection-cache");
        var foreign = membership(account, "selection-cache-foreign");
        foreign.setReviewSelected(true);
        memberships.flush();
        long accountId = Objects.requireNonNull(account.getId());
        selections.replaceSelection(member.getWorkspace().getId(), List.of(accountId));
        assertThat(member.isReviewSelected()).isTrue();
        assertThat(foreign.isReviewSelected()).isTrue();
        assertThat(WorkFixtures.inWorkspace(
                                member.getWorkspace().getId(),
                                () -> coverage.scope(WorkspacePortFixtures.reviewWorkspace(member.getWorkspace())))
                        .accountIds())
                .containsExactly(accountId);
        selections.replaceSelection(member.getWorkspace().getId(), List.of());
        assertThat(member.isReviewSelected()).isFalse();
        var memberId = member.getId();
        var foreignId = foreign.getId();
        entityManager.flush();
        entityManager.clear();
        assertThat(memberships.findById(memberId))
                .get()
                .extracting(Membership::isReviewSelected)
                .isEqualTo(false);
        assertThat(memberships.findById(foreignId))
                .get()
                .extracting(Membership::isReviewSelected)
                .isEqualTo(true);
    }

    @Test
    void shouldReturnOneMembershipWhenAnAccountHasTwoProviderIdentities() {
        var account = accounts.saveAndFlush(new Account("Two identities"));
        account.setFeedbackDeliveryEnabled(false);
        var accountId = Objects.requireNonNull(account.getId());
        link(account, IdentityProviderType.GITHUB, "https://identity-github.example.com", "123");
        link(account, IdentityProviderType.GITLAB, "https://identity-gitlab.example.com", "456");
        var member = membership(account, "identity-owner");
        assertThat(query.membershipsForAccount(accountId)).singleElement().satisfies(view -> {
            assertThat(view.workspaceId()).isEqualTo(member.getWorkspace().getId());
        });
        assertThat(preferences.preferencesForAccount(accountId))
                .get()
                .extracting(view -> view.practiceFeedbackDeliveryEnabled())
                .isEqualTo(false);
    }

    @Test
    void shouldExcludeLeftMembershipWhenAccountMembershipsAreRead() {
        var account = accounts.saveAndFlush(new Account("Former member"));
        var member = membership(account, "identity-left");
        member.setLeftAt(Instant.now());
        memberships.saveAndFlush(member);
        assertThat(query.membershipsForAccount(Objects.requireNonNull(account.getId())))
                .isEmpty();
        assertThat(memberships.findById(member.getId())).isPresent();
    }

    @Test
    void shouldNameTheWorkspaceOfALeftMembershipAmongTheMembershipWorkspaces() {
        var account = accounts.saveAndFlush(new Account("Former member"));
        var member = membership(account, "identity-left");
        member.setLeftAt(Instant.now());
        memberships.saveAndFlush(member);

        assertThat(membershipWorkspaces.membershipWorkspaceIds(Objects.requireNonNull(account.getId())))
                .containsExactly(member.getId().getWorkspaceId());
    }

    @Test
    void shouldListEveryCurrentMemberWhoseAccountIsNotDeletedWithoutAPage() {
        var active = accounts.saveAndFlush(new Account("Active developer"));
        var workspace = membership(active, "redaction-members").getWorkspace();
        var blocked = accounts.saveAndFlush(new Account("Blocked developer"));
        blocked.block();
        accounts.saveAndFlush(blocked);
        addMember(workspace, blocked, Membership.WorkspaceRole.MEMBER, null);
        var unclaimed = accounts.saveAndFlush(Account.unclaimed("Unclaimed developer"));
        addMember(workspace, unclaimed, Membership.WorkspaceRole.MEMBER, null);
        var running = erasing("Running developer");
        var failed = erasing("Failed developer");
        var deleted = erasing("Deleted developer");
        deleted.markDeleted();
        accounts.saveAndFlush(deleted);
        var former = erasing("Former developer");
        addMember(workspace, running, Membership.WorkspaceRole.MEMBER, null);
        addMember(workspace, failed, Membership.WorkspaceRole.MEMBER, null);
        addMember(workspace, deleted, Membership.WorkspaceRole.MEMBER, null);
        addMember(workspace, former, Membership.WorkspaceRole.MEMBER, Instant.now());
        membership(erasing("Foreign developer"), "foreign-erasing-members");

        assertThat(memberships.findAccountIdsToRedact(workspace.getId()))
                .containsExactly(active.getId(), blocked.getId(), unclaimed.getId(), running.getId(), failed.getId());
    }

    @Test
    void shouldListWhoIsOrWasAMemberAndNobodyWhoNeverJoined() {
        var current = accounts.saveAndFlush(new Account("Current developer"));
        var workspace = membership(current, "ever-joined-members").getWorkspace();
        var former = accounts.saveAndFlush(new Account("Former developer"));
        addMember(workspace, former, Membership.WorkspaceRole.MEMBER, Instant.now());
        var hiddenOnly = accounts.saveAndFlush(Account.unclaimed("Hidden contributor"));
        memberships.saveAndFlush(Membership.ofContributor(workspace, Objects.requireNonNull(hiddenOnly.getId())));
        var foreign = accounts.saveAndFlush(new Account("Foreign developer"));
        membership(foreign, "foreign-ever-joined-members");

        assertThat(roster.accountIdsEverJoined(workspace.getId()))
                .containsExactly(current.getId(), former.getId())
                .isEqualTo(Stream.of(current, former, hiddenOnly, foreign)
                        .map(account -> Objects.requireNonNull(account.getId()))
                        .filter(accountId -> workspaceMemberships.hasMembership(workspace.getId(), accountId))
                        .toList());
    }

    private Account erasing(String name) {
        var account = accounts.saveAndFlush(new Account(name));
        account.startDeletion(Instant.now());
        return accounts.saveAndFlush(account);
    }

    @Test
    void shouldRequireActiveCurrentAdministratorMembershipInTheRequestedWorkspace() {
        var active = accounts.saveAndFlush(new Account("Active administrator"));
        var member = membership(active, "bounded-administrators");
        var workspace = member.getWorkspace();
        member.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.saveAndFlush(member);
        var suspended = accounts.saveAndFlush(new Account("Suspended administrator"));
        suspended.block();
        accounts.saveAndFlush(suspended);
        addMember(workspace, suspended, Membership.WorkspaceRole.OWNER, null);
        var former = accounts.saveAndFlush(new Account("Former administrator"));
        addMember(workspace, former, Membership.WorkspaceRole.ADMIN, Instant.now());
        long id = Objects.requireNonNull(active.getId());
        assertThat(query.administratorAccountIds(workspace.getId())).containsExactly(id);
        assertThat(query.isAdministrator(workspace.getId(), id)).isTrue();
        assertThat(query.isAdministrator(workspace.getId(), Objects.requireNonNull(suspended.getId())))
                .isFalse();
        assertThat(query.isAdministrator(workspace.getId(), Objects.requireNonNull(former.getId())))
                .isFalse();
        assertThat(query.isAdministrator(Long.MAX_VALUE, id)).isFalse();
    }

    @Test
    void shouldReadAStatusThatTheSameTransactionChangedWithoutAFlush() {
        var account = accounts.saveAndFlush(new Account("Pending status"));
        var member = membership(account, "pending-status");
        member.setRole(Membership.WorkspaceRole.OWNER);
        memberships.saveAndFlush(member);
        long workspaceId = member.getWorkspace().getId();
        long id = Objects.requireNonNull(account.getId());

        assertFollowsAPendingBlock(account, () -> memberships.isActiveMember(workspaceId, id));
        assertFollowsAPendingBlock(account, () -> memberships.isActiveVisibleMember(workspaceId, id));
        assertFollowsAPendingBlock(account, () -> memberships.isAdministrator(workspaceId, id));
        assertFollowsAPendingBlock(
                account,
                () -> memberships.findAdministratorAccountIds(workspaceId).contains(id));
        assertFollowsAPendingBlock(
                account, () -> memberships.findOwnerAccountIds(workspaceId).contains(id));
        assertFollowsAPendingBlock(
                account,
                () -> memberships
                        .findEligibleAccountIds(workspaceId, List.of(id), false, true, true, List.of())
                        .contains(id));

        // The count and the redaction list hold a blocked account, so only a deletion takes it out.
        assertThat(countsMembersOf(workspaceId)).isTrue();
        account.startDeletion(Instant.now());
        assertThat(countsMembersOf(workspaceId)).isFalse();
        assertThat(memberships.findAccountIdsToRedact(workspaceId)).containsExactly(id);
        account.markDeleted();
        assertThat(memberships.findAccountIdsToRedact(workspaceId)).isEmpty();
    }

    private static void assertFollowsAPendingBlock(Account account, BooleanSupplier holds) {
        assertThat(holds.getAsBoolean()).isTrue();
        account.block();
        assertThat(holds.getAsBoolean()).isFalse();
        account.unblock(false);
    }

    private boolean countsMembersOf(long workspaceId) {
        return memberships.countViewableMembersOfTeamWorkspaces().stream()
                .anyMatch(count -> count.workspaceId() == workspaceId && count.members() == 1);
    }

    @Test
    void shouldNameTheLongestStandingOwnerFirst() {
        var newer = accounts.saveAndFlush(new Account("Newer owner"));
        var workspace = membership(newer, "owner-order").getWorkspace();
        var longest = accounts.saveAndFlush(new Account("Longest owner"));
        addMember(workspace, longest, Membership.WorkspaceRole.OWNER, null);
        for (var owner : List.of(newer, longest)) {
            var member = memberships
                    .findByWorkspace_IdAndId_AccountId(workspace.getId(), Objects.requireNonNull(owner.getId()))
                    .orElseThrow();
            member.setRole(Membership.WorkspaceRole.OWNER);
            member.setJoinedAt(Instant.parse(owner.equals(longest) ? "2026-01-01T00:00:00Z" : "2026-02-01T00:00:00Z"));
        }

        assertThat(memberships.findOwnerAccountIds(workspace.getId())).containsExactly(longest.getId(), newer.getId());
    }

    @Test
    void shouldNotWriteUnrelatedPendingChangesForAMemberCheck() {
        var account = accounts.saveAndFlush(new Account("Member check"));
        var workspace = membership(account, "member-check").getWorkspace();
        workspace.setDisplayName("Pending name");

        assertThat(memberships.isActiveMember(workspace.getId(), Objects.requireNonNull(account.getId())))
                .isTrue();

        assertThat(jdbc.queryForObject(
                        "SELECT display_name FROM workspace WHERE id = ?", String.class, workspace.getId()))
                .isEqualTo("member-check");
    }

    @Test
    void shouldHoldAWorkspaceAdminByTheRuleOfTheRoleCheck() {
        var admin = accounts.saveAndFlush(new Account("Workspace admin"));
        var member = membership(admin, "held-administrators");
        var workspace = member.getWorkspace();
        long workspaceId = workspace.getId();
        member.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.saveAndFlush(member);
        var ordinary = accounts.saveAndFlush(new Account("Ordinary member"));
        addMember(workspace, ordinary, Membership.WorkspaceRole.MEMBER, null);
        var former = accounts.saveAndFlush(new Account("Former owner"));
        addMember(workspace, former, Membership.WorkspaceRole.OWNER, Instant.now());
        var blocked = accounts.saveAndFlush(new Account("Blocked owner"));
        addMember(workspace, blocked, Membership.WorkspaceRole.OWNER, null);
        blocked.block();
        accounts.saveAndFlush(blocked);
        var instanceAdmin = new Account("Instance admin");
        instanceAdmin.setAppRole(Account.AppRole.APP_ADMIN);
        accounts.saveAndFlush(instanceAdmin);

        assertThat(holds(workspaceId, admin)).isTrue();
        assertThat(holds(workspaceId, ordinary)).isFalse();
        assertThat(holds(workspaceId, former)).isFalse();
        assertThat(holds(workspaceId, blocked)).isFalse();
        assertThat(holds(workspaceId, instanceAdmin)).isFalse();
        var grants = new ArrayList<Long>();
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                bound -> grants.add(bound.queryForObject("""
                INSERT INTO emergency_access(workspace_id,instance_admin_id,reason,started_at,expires_at)
                VALUES (?, ?, 'Restore access', now(), now() + interval '1 hour') RETURNING id
                """, Long.class, workspaceId, instanceAdmin.getId())));
        assertThat(holds(workspaceId, instanceAdmin))
                .as("a grant counts only in a request that entered with it")
                .isFalse();
        var entered = new ArrayList<Boolean>();
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                bound -> entered.add(EmergencyVisits.<Boolean>during(
                        workspaceId, grants.getFirst(), () -> holds(workspaceId, instanceAdmin))));
        assertThat(entered).containsExactly(true);
        assertThat(holds(membership(ordinary, "held-elsewhere").getWorkspace().getId(), admin))
                .isFalse();

        // An instance admin enters no personal space of someone else.
        long space = ((Number) entityManager
                        .createNativeQuery("INSERT INTO workspace (slug, display_name, account_login, account_type,"
                                + " status, kind, personal_account_id) VALUES ('me--heldpersonalspac', 'Personal space',"
                                + " 'me--heldpersonalspac', 'USER', 'ACTIVE', 'PERSONAL', :owner) RETURNING id")
                        .setParameter("owner", ordinary.getId())
                        .getSingleResult())
                .longValue();
        assertThat(holds(space, instanceAdmin)).isFalse();

        instanceAdmin.block();
        accounts.saveAndFlush(instanceAdmin);
        assertThat(holds(workspaceId, instanceAdmin)).isFalse();
    }

    private boolean holds(long workspaceId, Account account) {
        return memberLocks.holdAdmin(workspaceId, Objects.requireNonNull(account.getId()));
    }

    @Test
    void shouldSelectOnlyCurrentAccountsWithAnEnabledIdentityOnTheRequestedProvider() {
        var human = accounts.saveAndFlush(new Account("Eligible human"));
        var member = membership(human, "batch-review-eligibility");
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://batch-review.example.com"));
        var identity = new Identity();
        identity.setAccount(human);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("batch-review-human");
        identities.saveAndFlush(identity);
        var unclaimed = accounts.saveAndFlush(Account.unclaimed("Unclaimed human"));
        addMember(member.getWorkspace(), unclaimed, Membership.WorkspaceRole.MEMBER, null);
        long humanId = Objects.requireNonNull(human.getId());
        long unclaimedId = Objects.requireNonNull(unclaimed.getId());
        var ids = List.of(humanId, unclaimedId);
        assertThat(memberships.findEligibleAccountIds(
                        member.getWorkspace().getId(),
                        ids,
                        false,
                        false,
                        false,
                        List.of(Objects.requireNonNull(provider.getId()))))
                .containsExactly(human.getId());
        assertThat(memberships.findEligibleAccountIds(
                        member.getWorkspace().getId(), ids, false, false, true, List.of()))
                .containsExactlyInAnyOrderElementsOf(ids);
        // The change stays pending: the query itself must flush the identity before it reads the view.
        identity.setDisabledAt(Instant.now());
        assertThat(memberships.findEligibleAccountIds(
                        member.getWorkspace().getId(),
                        ids,
                        false,
                        false,
                        false,
                        List.of(Objects.requireNonNull(provider.getId()))))
                .isEmpty();
    }

    /** Each person answers the same whatever they chose about AI, so the answer tells nobody that choice. */
    @Test
    void shouldCallOnlyAVisibleMemberWithoutALinkToAToolOfTheWorkspaceUnlinked(
            @Autowired WorkspaceRepository workspaces, @Autowired ConnectionRepository connections) {
        String server = "https://gitlab.unlinked.example.com";
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces, connections, WorkspaceTestFixtures.gitLabPatWorkspace("unlinked-members"), server);
        long ws = Objects.requireNonNull(workspace.getId());
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, server)));
        for (var choice : List.of(AiChoice.NO_AI, AiChoice.CLOUD)) {
            var linked = member(workspace, choice);
            var identity = new Identity();
            identity.setAccount(linked);
            identity.setServerId(Objects.requireNonNull(provider.getId()));
            identity.setProviderUserKey("linked-" + choice);
            identities.saveAndFlush(identity);
            long linkedId = Objects.requireNonNull(linked.getId());
            long unlinkedId = Objects.requireNonNull(member(workspace, choice).getId());
            long hiddenId = Objects.requireNonNull(member(workspace, choice).getId());
            memberships
                    .findByWorkspace_IdAndId_AccountId(ws, hiddenId)
                    .orElseThrow()
                    .setHidden(true);

            assertThat(selections.unlinked(ws, unlinkedId)).as("%s", choice).isTrue();
            assertThat(selections.unlinked(ws, linkedId))
                    .as("linked, %s", choice)
                    .isFalse();
            assertThat(selections.unlinked(ws, hiddenId))
                    .as("hidden, %s", choice)
                    .isFalse();
            assertThat(selections.selectableAccountIds(ws, List.of(linkedId, unlinkedId, hiddenId)))
                    .containsExactly(linkedId);

            identity.setDisabledAt(Instant.now());
            identities.saveAndFlush(identity);
            assertThat(selections.unlinked(ws, linkedId))
                    .as("removed link, %s", choice)
                    .isTrue();
        }
    }

    private Account member(Workspace workspace, AiChoice choice) {
        var account = new Account("Member " + choice);
        account.setAiChoice(choice);
        account.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(account);
        addMember(workspace, account, Membership.WorkspaceRole.MEMBER, null);
        return account;
    }

    @Test
    void shouldExcludeHiddenAndNoAiMembersFromBothEligibilityReaders() {
        var visible = accounts.saveAndFlush(new Account("Visible eligible"));
        var member = membership(visible, "shared-eligibility");
        var hidden = accounts.saveAndFlush(new Account("Hidden developer"));
        addMember(member.getWorkspace(), hidden, Membership.WorkspaceRole.MEMBER, null);
        memberships
                .findByWorkspace_IdAndId_AccountId(
                        member.getWorkspace().getId(), Objects.requireNonNull(hidden.getId()))
                .orElseThrow()
                .setHidden(true);
        var noAi = new Account("No AI developer");
        noAi.setAiChoice(AiChoice.NO_AI);
        noAi.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(noAi);
        addMember(member.getWorkspace(), noAi, Membership.WorkspaceRole.MEMBER, null);
        List<Long> ids = List.of(
                Objects.requireNonNull(visible.getId()),
                Objects.requireNonNull(hidden.getId()),
                Objects.requireNonNull(noAi.getId()));
        assertThat(selections.eligibleAccountIds(member.getWorkspace().getId(), ids))
                .containsExactly(visible.getId());
        assertThat(coverage.eligibleAccountIds(member.getWorkspace().getId())).containsExactly(visible.getId());
        // What staff and members read leaves out the hidden member, and never depends on an AI choice.
        assertThat(selections.selectableAccountIds(member.getWorkspace().getId(), ids))
                .containsExactlyInAnyOrder(visible.getId(), noAi.getId());
        assertThat(selections.selectableAccountIds(member.getWorkspace().getId()))
                .containsExactlyInAnyOrder(visible.getId(), noAi.getId());
    }

    @Test
    void shouldRequireTheConnectedProviderIdentityThroughBothEligibilityReaders() {
        var linked = accounts.saveAndFlush(new Account("Linked developer"));
        var member = membership(linked, "connected-eligibility");
        var workspace = member.getWorkspace();
        var unlinked = accounts.saveAndFlush(new Account("Unlinked developer"));
        addMember(workspace, unlinked, Membership.WorkspaceRole.MEMBER, null);
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://eligibility.example.com"));
        var identity = new Identity();
        identity.setAccount(linked);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("123");
        identities.saveAndFlush(identity);
        var connection = connections.saveAndFlush(new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                new GitHubAppConfig(workspace.getId(), provider.getServerUrl())));
        ConnectionFixtures.connect(connectionLifecycle, connection);
        List<Long> ids = List.of(Objects.requireNonNull(linked.getId()), Objects.requireNonNull(unlinked.getId()));
        assertThat(selections.eligibleAccountIds(workspace.getId(), ids)).containsExactly(linked.getId());
        assertThat(coverage.eligibleAccountIds(workspace.getId())).containsExactly(linked.getId());

        String origin = "https://eligibility.gitlab.example.org";
        var second = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(origin, 42L, null)));
        ConnectionFixtures.connect(connectionLifecycle, second);
        assertThat(selections.selectableAccountIds(workspace.getId(), ids)).containsExactly(linked.getId());
        var other = accounts.saveAndFlush(new Account("GitLab developer"));
        addMember(workspace, other, Membership.WorkspaceRole.MEMBER, null);
        link(other, IdentityProviderType.GITLAB, origin, "123");
        assertThat(coverage.eligibleAccountIds(workspace.getId()))
                .containsExactlyInAnyOrder(linked.getId(), other.getId());
        assertThat(selections.selectableAccountIds(workspace.getId()))
                .containsExactlyInAnyOrder(linked.getId(), other.getId());
    }

    @Test
    void shouldIncludeThenExcludeTheSelectedAccountWhenReviewCoverageChanges() {
        var human = accounts.saveAndFlush(new Account("Selected human"));
        var member = membership(human, "selected-account-coverage");
        var workspace = member.getWorkspace();
        long accountId = Objects.requireNonNull(human.getId());
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.reviewWorkspace(workspace),
                new WorkspaceReviewScope(ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of(accountId)));
        assertThat(WorkFixtures.inWorkspace(
                                workspace.getId(),
                                () -> coverage.scope(WorkspacePortFixtures.reviewWorkspace(workspace)))
                        .accountIds())
                .containsExactly(accountId);
        assertThat(member.isReviewSelected()).isTrue();
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.reviewWorkspace(workspace),
                new WorkspaceReviewScope(ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of()));
        assertThat(WorkFixtures.inWorkspace(
                                workspace.getId(),
                                () -> coverage.scope(WorkspacePortFixtures.reviewWorkspace(workspace)))
                        .accountIds())
                .isEmpty();
        assertThat(member.isReviewSelected()).isFalse();
    }

    private void addMember(
            Workspace workspace, Account account, Membership.WorkspaceRole role, @Nullable Instant leftAt) {
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), account.getId()));
        member.setRole(role);
        if (leftAt != null) member.setJoinedAt(leftAt.minusSeconds(1));
        member.setLeftAt(leftAt);
        memberships.saveAndFlush(member);
    }

    private void link(Account account, IdentityProviderType type, String origin, String key) {
        var provider = providers
                .findByTypeAndServerUrl(type, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, origin)));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(key);
        identities.saveAndFlush(identity);
    }

    private Membership membership(Account account, String slug) {
        var workspace = new Workspace();
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName(slug);
        workspace.setAccountLogin(slug);
        workspace.setAccountType(AccountType.ORG);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, workspace);
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), account.getId()));
        return memberships.saveAndFlush(member);
    }
}
