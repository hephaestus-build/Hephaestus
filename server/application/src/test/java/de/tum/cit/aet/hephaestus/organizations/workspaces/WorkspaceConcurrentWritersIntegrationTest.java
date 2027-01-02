package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceSlugConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each test holds a first writer's transaction open until PostgreSQL shows the second writer waiting on a lock,
 * then commits it, so the interleaving is the same on every run.
 */
@DisplayName("Concurrent writers over PostgreSQL")
class WorkspaceConcurrentWritersIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceSettingsService settings;

    @Autowired
    private WorkspaceService creations;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private Removals removals;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private ProviderMembers providerMembers;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private OwnerScope owners;

    /** Each writer runs in the organization of the test, as a request of it does. */
    private final ExecutorService threads = new ThreadPoolExecutor(3, 3, 0, SECONDS, new LinkedBlockingQueue<>()) {
        @Override
        public void execute(Runnable task) {
            super.execute(OrganizationJobs.capture(task));
        }
    };

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    void shouldKeepThePurgeWhenASuspendRacesIt() throws Exception {
        String slug = "race-" + UUID.randomUUID().toString().substring(0, 8);
        long workspaceId = Objects.requireNonNull(workspaceRepository
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(slug))
                .getId());

        Future<Throwable> suspend = OrganizationJobs.workspace(workspaceId)
                .call(() -> whileFirstWriterHoldsItsTransaction(
                        () -> purgeIdle(lifecycle, slug), () -> lifecycle.suspendWorkspace(slug)));

        assertThat(suspend.get(30, SECONDS)).isInstanceOf(WorkspaceLifecycleViolationException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspaceId))
                .isEqualTo("PURGED");
    }

    @Test
    void shouldLeaveNoWorkflowWhenAPurgeRacesItsSave() throws Exception {
        String slug = "race-" + UUID.randomUUID().toString().substring(0, 8);
        long workspaceId = Objects.requireNonNull(workspaceRepository
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(slug))
                .getId());

        // The purge keeps the row of a team workspace, so no foreign key refuses a Workflow that is saved beside it.
        Future<Throwable> purge = whileFirstWriterHoldsItsTransaction(
                () -> {
                    assertThat(workspaceLocks.lockActive(workspaceId)).isPresent();
                    published.followPractice(workspaceId, "hand-off", "Name the issue.", "issue");
                },
                () -> purgeIdle(lifecycle, slug));

        assertThat(purge.get(30, SECONDS)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspaceId))
                .isEqualTo("PURGED");
        // Row security shows the versions only to a transaction that is bound to their workspace.
        assertThat(transactions.<Long>execute(status -> {
                    owners.ofWorkspaceJob(workspaceId);
                    return Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT count(*) FROM workflow_version WHERE workspace_id = ?", Long.class, workspaceId));
                }))
                .isZero();
    }

    @Test
    void shouldKeepTheLaterChoiceWhenTwoAdminsChangeTheSameFeature() throws Exception {
        var workspace = WorkspaceTestFixtures.activeWorkspace(
                "race-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.getFeatures().applyPatch(practices(true));
        long workspaceId = Objects.requireNonNull(
                workspaceRepository.saveAndFlush(workspace).getId());

        Future<Throwable> second = whileFirstWriterHoldsItsTransaction(
                () -> settings.updateFeatures(workspaceId, practices(false)),
                () -> settings.updateFeatures(workspaceId, practices(true)));

        assertThat(second.get(30, SECONDS)).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT practices_enabled FROM workspace WHERE id = ?", Boolean.class, workspaceId))
                .isTrue();
    }

    @Test
    void shouldKeepTheLaterChoiceWhenTwoAdminsChangeThePasskeyPolicy() throws Exception {
        long workspaceId = Objects.requireNonNull(workspaceRepository
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                        "race-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId());

        Future<Throwable> second = whileFirstWriterHoldsItsTransaction(
                () -> settings.updatePasskeyPolicy(workspaceId, true),
                () -> settings.updatePasskeyPolicy(workspaceId, false));

        assertThat(second.get(30, SECONDS)).isNull();
        assertThat(settings.isAdminPasskeyRequired(workspaceId)).isFalse();
    }

    @Test
    void shouldKeepAnAdminsChoiceWhenARosterSyncReadTheWorkspaceBeforeIt() {
        var workspace = workspaceRepository.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "race-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(workspace.getId());

        transactions.executeWithoutResult(status -> {
            assertThat(workspaceRepository.findById(workspaceId)).isPresent();
            CompletableFuture.runAsync(() -> settings.updatePasskeyPolicy(workspaceId, true), threads)
                    .join();
            ProviderSyncs.sync(transactions, providerSyncLocks, providerMembers, workspace, Map.of());
        });

        assertThat(jdbc.queryForMap(
                        "SELECT admin_passkey_required, members_synced_at IS NOT NULL AS synced FROM workspace"
                                + " WHERE id = ?",
                        workspaceId))
                .containsEntry("admin_passkey_required", true)
                .containsEntry("synced", true);
    }

    @Test
    void shouldNameTheSlugWhenAnotherWorkspaceTakesItMeanwhile() throws Exception {
        String slug = "race-" + UUID.randomUUID().toString().substring(0, 8);

        Future<Throwable> second = whileFirstWriterHoldsItsTransaction(
                () -> creations.createForAccount(slug, "First", "first", AccountType.ORG, null),
                () -> transactions.executeWithoutResult(
                        status -> creations.createForAccount(slug, "Second", "second", AccountType.ORG, null)));

        assertThat(second.get(30, SECONDS)).isInstanceOf(WorkspaceSlugConflictException.class);
    }

    private static UpdateWorkspaceFeaturesRequestDTO practices(boolean enabled) {
        return new UpdateWorkspaceFeaturesRequestDTO(enabled, null, null, null);
    }

    @Test
    void shouldReturnTheSameOrganizationWhenTwoWritersCreateItTogether() throws Exception {
        long serverId = Objects.requireNonNull(ensureGitHubProvider().getId());
        long nativeId = 7_000_000_000L + (UUID.randomUUID().getMostSignificantBits() & 0xFFFFFF);
        AtomicLong firstId = new AtomicLong();

        Future<Throwable> second = whileFirstWriterHoldsItsTransaction(
                () -> firstId.set(Objects.requireNonNull(organizations
                        .upsertIdentity(nativeId, "first-login", serverId)
                        .getId())),
                () -> organizations.upsertIdentity(nativeId, "second-login", serverId));

        assertThat(second.get(30, SECONDS)).isNull();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM github.organization WHERE native_id = ? AND server_id = ?",
                        Long.class,
                        nativeId,
                        serverId))
                .containsExactly(firstId.get());
        assertThat(jdbc.queryForObject(
                        "SELECT login FROM github.organization WHERE id = ?", String.class, firstId.get()))
                .isEqualTo("second-login");
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void shouldKeepAPersonsRoleWhenAProviderGrantWaitsForTheManualChange(boolean fullRoster, boolean rejoining)
            throws Exception {
        var fixture = memberFixture();
        if (rejoining) grant(fixture, null, false);

        Future<Throwable> provider = whileFirstWriterHoldsItsTransaction(
                fixtureSql.transactionsOf(fixture.workspace().getId()),
                () -> assignRole(fixture, Membership.WorkspaceRole.ADMIN),
                () -> grant(fixture, ProviderMembers.Role.ADMIN, fullRoster));

        assertThat(provider.get(30, SECONDS)).isNull();
        assertMembership(fixture, Membership.WorkspaceRole.ADMIN, Membership.RoleSource.PERSON);
        assertRoleChanges(fixture, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldApplyTheManualRoleAfterAConcurrentProviderPromotion(boolean fullRoster) throws Exception {
        var fixture = memberFixture();

        Future<Throwable> manual = whileFirstWriterHoldsItsTransaction(
                fixtureSql.transactionsOf(fixture.workspace().getId()),
                () -> grant(fixture, ProviderMembers.Role.ADMIN, fullRoster),
                () -> assignRole(fixture, Membership.WorkspaceRole.MEMBER));

        assertThat(manual.get(30, SECONDS)).isNull();
        assertMembership(fixture, Membership.WorkspaceRole.MEMBER, Membership.RoleSource.PERSON);
        assertRoleChanges(fixture, 2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordOneRoleChangeWhenTwoProviderGrantsPromoteTheSameMember(boolean fullRoster) throws Exception {
        var fixture = memberFixture();

        Future<Throwable> provider = whileFirstWriterHoldsItsTransaction(
                fixtureSql.transactionsOf(fixture.workspace().getId()),
                () -> grant(fixture, ProviderMembers.Role.ADMIN, fullRoster),
                () -> grant(fixture, ProviderMembers.Role.ADMIN, fullRoster));

        assertThat(provider.get(30, SECONDS)).isNull();
        assertMembership(fixture, Membership.WorkspaceRole.ADMIN, Membership.RoleSource.PROVIDER);
        assertRoleChanges(fixture, 1);
    }

    /** An empty roster holds no person's key. The workspace lock must order it after the leave. */
    @Test
    void shouldKeepThePersonsLeaveWhenAnEmptyRosterWaitsForIt() throws Exception {
        var fixture = memberFixture();
        var workspace = fixture.workspace();

        var sync = whileFirstWriterHoldsItsTransaction(
                () -> workspaceMembershipService.leave(workspace.getId(), fixture.accountId()),
                () -> ProviderSyncs.sync(transactions, providerSyncLocks, providerMembers, workspace, Map.of()));

        assertThat(sync.get(30, SECONDS)).isNull();
        var member = workspaceMembershipService.getMembership(workspace.getId(), fixture.accountId());
        assertThat(member.getLeftAt()).isNotNull();
        assertThat(member.getRoleSource()).isEqualTo(Membership.RoleSource.PERSON);
        assertThat(departures(fixture)).isEqualTo(1);
    }

    /** What an owner asks for. The first three are about another member, the target. */
    private enum OwnerRequest {
        CHANGE_ROLE,
        REMOVE,
        FOLLOW_PROVIDER,
        DELETE_WORKSPACE
    }

    /** @param rest the role that the acting person has left, none after their removal */
    @ParameterizedTest
    @CsvSource({
        "CHANGE_ROLE, MEMBER",
        "CHANGE_ROLE,",
        "REMOVE, MEMBER",
        "REMOVE,",
        "FOLLOW_PROVIDER, MEMBER",
        "FOLLOW_PROVIDER,",
        "DELETE_WORKSPACE, ADMIN",
        "DELETE_WORKSPACE,"
    })
    void shouldDecideWithTheRoleThatTheActingPersonHasWhenTheRequestIsDecided(
            OwnerRequest request, Membership.@Nullable WorkspaceRole rest) throws Exception {
        var target = memberFixture();
        assignRole(target, Membership.WorkspaceRole.MEMBER);
        var workspace = target.workspace();
        long owner = ownerOf(workspace);
        long acting = anotherOwner(workspace);
        var before = stateOf(target);

        Future<Throwable> decided = whileFirstWriterHoldsItsTransaction(
                () -> asOwner(owner, workspace, () -> changeOrRemove(workspace, acting, rest)),
                () -> asOwner(acting, workspace, () -> send(request, target)));

        assertThat(decided.get(30, SECONDS)).isInstanceOf(InsufficientWorkspacePermissionsException.class);
        assertThat(stateOf(target)).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(names = {"CHANGE_ROLE", "REMOVE", "FOLLOW_PROVIDER"})
    void shouldDecideBothRequestsInTurnWhenTheActingPersonLosesTheRoleAfterwards(OwnerRequest request)
            throws Exception {
        var target = memberFixture();
        assignRole(target, Membership.WorkspaceRole.MEMBER);
        var workspace = target.workspace();
        long owner = ownerOf(workspace);
        long acting = anotherOwner(workspace);
        var before = stateOf(target);

        Future<Throwable> removal = whileFirstWriterHoldsItsTransaction(
                () -> asOwner(acting, workspace, () -> send(request, target)),
                () -> asOwner(owner, workspace, () -> changeOrRemove(workspace, acting, null)));

        assertThat(removal.get(30, SECONDS)).isNull();
        assertThat(stateOf(target)).isNotEqualTo(before);
        assertThat(workspaceMembershipRepository.findStandingRole(workspace.getId(), acting))
                .isEmpty();
    }

    private void send(OwnerRequest request, MemberFixture target) {
        long workspaceId = target.workspace().getId();
        switch (request) {
            case CHANGE_ROLE ->
                workspaceMembershipService.assignRole(workspaceId, target.accountId(), Membership.WorkspaceRole.ADMIN);
            case REMOVE -> workspaceMembershipService.removeMembership(workspaceId, target.accountId());
            case FOLLOW_PROVIDER -> workspaceMembershipService.followProviderRole(workspaceId, target.accountId());
            case DELETE_WORKSPACE ->
                lifecycle.purgeWorkspace(
                        Objects.requireNonNull(WorkspaceContextHolder.getContext()), CurrentAccount.requireId());
        }
    }

    private void changeOrRemove(Workspace workspace, long accountId, Membership.@Nullable WorkspaceRole role) {
        if (role == null) workspaceMembershipService.removeMembership(workspace.getId(), accountId);
        else workspaceMembershipService.assignRole(workspace.getId(), accountId, role);
    }

    /** The person opened the workspace as an owner, whatever role they have when the work runs. */
    private static void asOwner(long accountId, Workspace workspace, Runnable work) {
        WorkspaceRequest.run(accountId, workspace, Membership.WorkspaceRole.OWNER, work);
    }

    /** A second owner. Both owners can sign in, so that either can go. */
    private long anotherOwner(Workspace workspace) {
        var user = persistUser(workspace.getWorkspaceSlug() + "-second-owner");
        ensureMembership(workspace, user, Membership.WorkspaceRole.OWNER);
        jdbc.update("""
                UPDATE account SET status = 'ACTIVE'
                WHERE id IN (SELECT account_id FROM membership WHERE workspace_id = ? AND role = 'OWNER')
                """, workspace.getId());
        return accountId(user);
    }

    /** What a request of {@link OwnerRequest} can change. */
    private Map<String, @Nullable Object> stateOf(MemberFixture target) {
        return jdbc.queryForMap("""
                SELECT w.status, w.deletion_requested_at, m.role, m.role_source, m.left_at
                FROM workspace w JOIN membership m ON m.workspace_id = w.id
                WHERE w.id = ? AND m.account_id = ?
                """, target.workspace().getId(), target.accountId());
    }

    /**
     * An administrator's erasure of a person holds the person's key and then locks both their account rows. A provider
     * sync that lists the administrator and then the person must not lock the administrator's account while it waits
     * for the person's key, or the two deadlock (#6190). A writer that holds the person's key queues the erasure and
     * then the sync behind it, so the sync asks for the key while the erasure waits for it.
     */
    @Test
    void shouldLetAnAdministratorsErasureFinishWhileAProviderSyncListsTheAdministratorAndThePerson() throws Exception {
        var fixture = memberFixture();
        var administratorUser =
                persistUser("erasing-admin-" + UUID.randomUUID().toString().substring(0, 8));
        long administratorUserId = Objects.requireNonNull(administratorUser.getId());
        long administratorId = accountId(administratorUser);
        jdbc.update("UPDATE account SET status='ACTIVE',organization_admin=true WHERE id=?", administratorId);
        var actor = actor(userRepository.findById(fixture.userId()).orElseThrow());
        var person = new PersonIdentity(actor.serverId(), actor.providerUserKey(), null);
        UUID request = Objects.requireNonNull(personData
                .preview(administratorId, fixture.accountId(), List.of())
                .request()
                .getId());

        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger writerBackend = new AtomicInteger();
        Future<?> writer = threads.submit(() -> transactions.executeWithoutResult(status -> {
            assertThat(removals.holdForWrite(List.of(person))).isTrue();
            writerBackend.set(backend());
            writing.countDown();
            await(release);
        }));
        try {
            assertThat(writing.await(30, SECONDS)).isTrue();
            AtomicInteger erasureBackend = new AtomicInteger();
            Future<Throwable> erasure = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                erasureBackend.set(backend());
                personData.requestErasure(request, administratorId, true, false);
            })));
            awaitBlockedBy(erasureBackend, writerBackend.get(), erasure);
            AtomicInteger syncBackend = new AtomicInteger();
            Future<Throwable> sync = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                syncBackend.set(backend());
                var held = providerSyncLocks
                        .lockUsers(fixture.workspace().getId(), List.of(administratorUserId, fixture.userId()))
                        .orElseThrow();
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(administratorUserId, Optional.of(ProviderMembers.Role.MEMBER)));
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(fixture.userId(), Optional.of(ProviderMembers.Role.MEMBER)));
            })));
            awaitBlockedBy(syncBackend, erasureBackend.get(), sync);
            release.countDown();
            writer.get(30, SECONDS);

            assertThat(erasure.get(30, SECONDS)).isNull();
            assertThat(sync.get(30, SECONDS)).isNull();
        } finally {
            release.countDown();
        }
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id=?", String.class, request))
                .isEqualTo("ERASING");
        var administratorMember = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(fixture.workspace().getId(), administratorId)
                .orElseThrow();
        assertThat(administratorMember.getRoleSource()).isEqualTo(Membership.RoleSource.PROVIDER);
        assertThat(administratorMember.getLeftAt()).isNull();
        assertThat(workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(fixture.workspace().getId(), fixture.accountId())
                        .orElseThrow()
                        .getLeftAt())
                .as("the sync that waited for the erasure leaves the membership that the erasure removes (#6797)")
                .isNull();
    }

    /**
     * A provider sync takes its people's keys before it locks the workspace, so it holds no workspace row while it
     * waits for a key. Here it waits behind a queued erasure, and the workspace stays free for its other writers. With
     * the opposite order, every workspace writer would wait for that key too (#6190).
     */
    @Test
    void shouldHoldNoWorkspaceRowWhileAProviderSyncWaitsForAKey() throws Exception {
        var fixture = memberFixture();
        var administratorUser =
                persistUser("erasing-admin-" + UUID.randomUUID().toString().substring(0, 8));
        long administratorId = accountId(administratorUser);
        jdbc.update("UPDATE account SET status='ACTIVE',organization_admin=true WHERE id=?", administratorId);
        var actor = actor(userRepository.findById(fixture.userId()).orElseThrow());
        var person = new PersonIdentity(actor.serverId(), actor.providerUserKey(), null);
        UUID request = Objects.requireNonNull(personData
                .preview(administratorId, fixture.accountId(), List.of())
                .request()
                .getId());
        long workspaceId = fixture.workspace().getId();

        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger writerBackend = new AtomicInteger();
        Future<Throwable> writer = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
            assertThat(removals.holdForWrite(List.of(person))).isTrue();
            writerBackend.set(backend());
            writing.countDown();
            await(release);
        })));
        try {
            assertThat(writing.await(30, SECONDS)).isTrue();
            AtomicInteger erasureBackend = new AtomicInteger();
            Future<Throwable> erasure = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                erasureBackend.set(backend());
                personData.requestErasure(request, administratorId, true, false);
            })));
            awaitBlockedBy(erasureBackend, writerBackend.get(), erasure);
            AtomicInteger syncBackend = new AtomicInteger();
            Future<Throwable> sync = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                syncBackend.set(backend());
                var held = providerSyncLocks
                        .lockUsers(workspaceId, List.of(fixture.userId()))
                        .orElseThrow();
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(fixture.userId(), Optional.of(ProviderMembers.Role.MEMBER)));
            })));
            awaitBlockedBy(syncBackend, erasureBackend.get(), sync);
            assertThat(jdbc.queryForObject(
                            "SELECT 1 FROM workspace WHERE id = ? FOR SHARE NOWAIT", Integer.class, workspaceId))
                    .as("the waiting sync holds no lock on the workspace row")
                    .isEqualTo(1);
            release.countDown();

            assertThat(writer.get(30, SECONDS)).as("the writer").isNull();
            assertThat(erasure.get(30, SECONDS)).as("the erasure").isNull();
            assertThat(sync.get(30, SECONDS)).as("the sync").isNull();
        } finally {
            release.countDown();
        }
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id=?", String.class, request))
                .isEqualTo("ERASING");
    }

    /**
     * A sync writes only the people whose keys it holds. A member listed after the sync chose whom to hold keeps their
     * grant, and a new person listed then is not added: the next sync decides both.
     */
    @Test
    void shouldLeaveThePeopleThatAProviderSyncDidNotHold() {
        var fixture = memberFixture();
        long newcomer = Objects.requireNonNull(
                persistUser("unheld-" + UUID.randomUUID().toString().substring(0, 8))
                        .getId());
        Integer before = memberCount(fixture);

        int added = Objects.requireNonNull(fixtureSql
                .transactionsOf(fixture.workspace().getId())
                .execute(status -> {
                    var sync = providerSyncLocks
                            .lockUsers(fixture.workspace().getId(), List.of())
                            .orElseThrow();
                    providerMembers.apply(
                            sync,
                            WorkspaceTestFixtures.connectionOf(sync.workspace()),
                            new ProviderMembers.Complete(Map.of(
                                    fixture.userId(),
                                    ProviderMembers.Role.ADMIN,
                                    newcomer,
                                    ProviderMembers.Role.MEMBER)));
                    return providerMembers.apply(
                            sync,
                            WorkspaceTestFixtures.connectionOf(sync.workspace()),
                            new ProviderMembers.Incomplete(Set.of(newcomer), Set.of(newcomer)));
                }));

        assertThat(added).isZero();
        var member = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(fixture.workspace().getId(), fixture.accountId())
                .orElseThrow();
        assertThat(member.getRole()).isEqualTo(Membership.WorkspaceRole.MEMBER);
        assertThat(member.getLeftAt()).isNull();
        assertThat(memberCount(fixture)).as("no newcomer").isEqualTo(before);
    }

    /**
     * A roster sync that no longer lists a person whom an erasure is deleting writes no departure for them. The erasure
     * removes the membership itself, and a departure written between its steps would outlive it (#6797).
     */
    @Test
    void shouldWriteNoDepartureForAPersonThatAnErasureIsDeleting() {
        var fixture = memberFixture();
        long administratorId =
                Objects.requireNonNull(persistOrganizationAdmin("Erasing admin").getId());
        UUID request = admittedErasure(administratorId, fixture.accountId());

        ProviderSyncs.sync(transactions, providerSyncLocks, providerMembers, fixture.workspace(), Map.of());

        assertThat(workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(fixture.workspace().getId(), fixture.accountId())
                        .orElseThrow()
                        .getLeftAt())
                .as("the erasure, not the sync, ends this membership")
                .isNull();
        personData.run(request);
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id=?", String.class, request))
                .isEqualTo("COMPLETE");
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        fixture.workspace().getId(), fixture.accountId()))
                .isEmpty();
        assertThat(departures(fixture))
                .as("no departure about the erased person")
                .isZero();
    }

    /**
     * A team join, a submission and a team mentor run lock the workspace and then an account row. A provider sync that
     * locked a listed person's account before the workspace would deadlock with such a writer. It takes the workspace
     * first, so it waits for the writer and holds no account row meanwhile.
     */
    @Test
    void shouldLetAWriterOfTheWorkspaceAndThenAnAccountFinishWhileAProviderSyncListsThatPerson() throws Exception {
        var fixture = memberFixture();
        long workspaceId = fixture.workspace().getId();
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", fixture.accountId());

        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger writerBackend = new AtomicInteger();
        Future<Throwable> writer = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
            assertThat(workspaceLocks.holdActive(workspaceId)).isTrue();
            writerBackend.set(backend());
            holding.countDown();
            await(release);
            assertThat(removals.holdForAccount(fixture.accountId(), Removals.AccountWrite.RECORD))
                    .isTrue();
        })));
        try {
            assertThat(holding.await(30, SECONDS)).isTrue();
            AtomicInteger syncBackend = new AtomicInteger();
            Future<Throwable> sync = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                syncBackend.set(backend());
                var held = providerSyncLocks
                        .lockUsers(workspaceId, List.of(fixture.userId()))
                        .orElseThrow();
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(fixture.userId(), Optional.of(ProviderMembers.Role.ADMIN)));
            })));
            awaitBlockedBy(syncBackend, writerBackend.get(), sync);
            release.countDown();

            assertThat(writer.get(30, SECONDS)).as("the writer").isNull();
            assertThat(sync.get(30, SECONDS)).as("the sync").isNull();
        } finally {
            release.countDown();
        }
        assertThat(workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(workspaceId, fixture.accountId())
                        .orElseThrow()
                        .getRole())
                .isEqualTo(Membership.WorkspaceRole.ADMIN);
    }

    /**
     * An erasure step holds the account row of the person whom it deletes. A provider sync that lists that person
     * leaves the row unlocked, so it does not wait for the step while it holds the workspace. Here a transaction holds
     * the row as an erasure step does, and the sync must commit meanwhile.
     */
    @Test
    void shouldLetAProviderSyncFinishWhileAnErasureStepHoldsTheListedPersonsAccount() throws Exception {
        var fixture = memberFixture();
        long administratorId =
                Objects.requireNonNull(persistOrganizationAdmin("Erasing admin").getId());
        admittedErasure(administratorId, fixture.accountId());

        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Throwable> step = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM account WHERE id=? FOR NO KEY UPDATE", Long.class, fixture.accountId());
            holding.countDown();
            await(release);
        })));
        try {
            assertThat(holding.await(30, SECONDS)).isTrue();
            Future<Throwable> sync = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                var held = providerSyncLocks
                        .lockUsers(fixture.workspace().getId(), List.of(fixture.userId()))
                        .orElseThrow();
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(fixture.userId(), Optional.empty()));
            })));

            assertThat(sync.get(30, SECONDS))
                    .as("the sync commits while the step holds the account")
                    .isNull();
            release.countDown();
            assertThat(step.get(30, SECONDS)).isNull();
        } finally {
            release.countDown();
        }
        assertThat(workspaceMembershipRepository
                        .findByWorkspace_IdAndId_AccountId(fixture.workspace().getId(), fixture.accountId())
                        .orElseThrow()
                        .getLeftAt())
                .as("the erasure, not the sync, ends this membership")
                .isNull();
    }

    /**
     * A provider sync that lists the administrator who authorized an erasure holds the workspace and then waits for
     * another listed person's account. Each erasure step takes the person's workspace rows before the administrator's
     * and the person's account rows, as the sync does, so the step waits without holding the administrator's row
     * (#6803).
     */
    @Test
    void shouldLetAnErasureStepFinishWhileAProviderSyncListsTheAdministrator() throws Exception {
        var fixture = memberFixture();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        // Made first, so the sync reaches this person's account row before the administrator's.
        var listedUser = persistUser("listed-" + suffix);
        long listedUserId = Objects.requireNonNull(listedUser.getId());
        long listedId = accountId(listedUser);
        var administratorUser = persistUser("erasing-admin-" + suffix);
        long administratorUserId = Objects.requireNonNull(administratorUser.getId());
        long administratorId = accountId(administratorUser);
        jdbc.update("UPDATE account SET status='ACTIVE',organization_admin=true WHERE id=?", administratorId);
        UUID request = admittedErasure(administratorId, fixture.accountId());
        ErasureFixtures.pastTheOpenWrites(jdbc, request);

        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger holderBackend = new AtomicInteger();
        Future<?> holder = threads.submit(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM account WHERE id=? FOR UPDATE", Long.class, listedId);
            holderBackend.set(backend());
            holding.countDown();
            await(release);
        }));
        try {
            assertThat(holding.await(30, SECONDS)).isTrue();
            AtomicInteger syncBackend = new AtomicInteger();
            Future<Throwable> sync = threads.submit(failureOf(() -> transactions.executeWithoutResult(status -> {
                syncBackend.set(backend());
                var held = providerSyncLocks
                        .lockUsers(fixture.workspace().getId(), List.of(listedUserId, administratorUserId))
                        .orElseThrow();
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(listedUserId, Optional.of(ProviderMembers.Role.MEMBER)));
                providerMembers.apply(
                        held,
                        WorkspaceTestFixtures.connectionOf(held.workspace()),
                        new ProviderMembers.One(administratorUserId, Optional.of(ProviderMembers.Role.MEMBER)));
            })));
            awaitBlockedBy(syncBackend, holderBackend.get(), sync);
            Future<Throwable> erasure = threads.submit(failureOf(() -> personData.run(request)));
            awaitDoneOrBlockedBy(erasure, syncBackend.get());
            release.countDown();
            holder.get(30, SECONDS);

            assertThat(erasure.get(30, SECONDS)).isNull();
            assertThat(sync.get(30, SECONDS)).isNull();
        } finally {
            release.countDown();
        }
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id=?", String.class, request))
                .isEqualTo("COMPLETE");
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        fixture.workspace().getId(), administratorId))
                .isPresent();
    }

    @Test
    void shouldHoldTheStoredWorkspaceWhenAProviderSyncReadItBeforeAnotherTransactionChangedIt() {
        MemberFixture fixture = memberFixture();
        long workspaceId = fixture.workspace().getId();
        Instant synced = Instant.parse("2026-05-01T10:00:00Z");

        transactions.executeWithoutResult(status -> {
            assertThat(workspaceRepository.findById(workspaceId)).isPresent();
            CompletableFuture.runAsync(() -> jdbc.update(
                            "UPDATE workspace SET status = 'SUSPENDED', members_synced_at = ? WHERE id = ?",
                            Timestamp.from(synced),
                            workspaceId))
                    .join();

            var sync = providerSyncLocks
                    .lockUsers(workspaceId, List.of(fixture.userId()))
                    .orElseThrow();

            assertThat(sync.active()).isFalse();
            assertThat(sync.workspace().getMembersSyncedAt()).isEqualTo(synced);
        });
    }

    /** A preview of the person's account and its erasure, admitted by {@code administratorId}. */
    private UUID admittedErasure(long administratorId, long accountId) {
        UUID request = Objects.requireNonNull(personData
                .preview(administratorId, accountId, List.of())
                .request()
                .getId());
        personData.requestErasure(request, administratorId, true, false);
        return request;
    }

    private @Nullable Integer departures(MemberFixture fixture) {
        return WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                fixture.workspace().getId(),
                bound -> bound.queryForObject(
                        """
                SELECT count(*) FROM config_audit_event
                WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ? AND action = 'DELETED'
                """, Integer.class, fixture.workspace().getId(), Long.toString(fixture.accountId())));
    }

    /** Waits until {@code contender} is done, or a session waits for the session {@code blocker}. */
    private void awaitDoneOrBlockedBy(Future<Throwable> contender, int blocker) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            if (contender.isDone()) return;
            Integer blocked = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                    Integer.class,
                    blocker);
            if (blocked != null && blocked > 0) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The contender neither finished nor waited");
    }

    private @Nullable Integer memberCount(MemberFixture fixture) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM membership WHERE workspace_id = ?",
                Integer.class,
                fixture.workspace().getId());
    }

    private record MemberFixture(Workspace workspace, long userId, long accountId) {}

    private MemberFixture memberFixture() {
        String slug = "roles-" + UUID.randomUUID().toString().substring(0, 8);
        var owner = persistUser(slug + "-owner");
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, owner);
        ProviderSyncs.designate(workspace);
        var user = persistUser(slug + "-member");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        return new MemberFixture(workspace, Objects.requireNonNull(user.getId()), accountId(user));
    }

    private void grant(MemberFixture fixture, ProviderMembers.@Nullable Role role, boolean fullRoster) {
        fixtureSql.transactionsOf(fixture.workspace().getId()).executeWithoutResult(status -> {
            var sync = providerSyncLocks
                    .lockUsers(fixture.workspace().getId(), List.of(fixture.userId()))
                    .orElseThrow();
            if (fullRoster)
                providerMembers.apply(
                        sync,
                        WorkspaceTestFixtures.connectionOf(sync.workspace()),
                        new ProviderMembers.Complete(Map.of(fixture.userId(), Objects.requireNonNull(role))));
            else
                providerMembers.apply(
                        sync,
                        WorkspaceTestFixtures.connectionOf(sync.workspace()),
                        new ProviderMembers.One(fixture.userId(), Optional.ofNullable(role)));
        });
    }

    private void assignRole(MemberFixture fixture, Membership.WorkspaceRole role) {
        asOwner(
                ownerOf(fixture.workspace()),
                fixture.workspace(),
                () -> workspaceMembershipService.assignRole(fixture.workspace().getId(), fixture.accountId(), role));
    }

    private void assertMembership(MemberFixture fixture, Membership.WorkspaceRole role, Membership.RoleSource source) {
        var member =
                workspaceMembershipService.getMembership(fixture.workspace().getId(), fixture.accountId());
        assertThat(member.getRole()).isEqualTo(role);
        assertThat(member.getRoleSource()).isEqualTo(source);
        assertThat(member.getLeftAt()).isNull();
    }

    private void assertRoleChanges(MemberFixture fixture, int expected) {
        var roleChanges = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                fixture.workspace().getId(),
                bound -> bound.queryForObject(
                        """
                        SELECT count(*) FROM config_audit_event
                        WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ?
                          AND action = 'UPDATED' AND changed_keys @> ARRAY['role']
                        """, Integer.class, fixture.workspace().getId(), Long.toString(fixture.accountId())));
        assertThat(roleChanges).isEqualTo(expected);
    }

    /** Runs {@code first} in a transaction that commits only after {@code second} waits on its lock; returns its failure. */
    private Future<Throwable> whileFirstWriterHoldsItsTransaction(Runnable first, Runnable second) throws Exception {
        return whileFirstWriterHoldsItsTransaction(transactions, first, second);
    }

    private Future<Throwable> whileFirstWriterHoldsItsTransaction(
            TransactionTemplate transactions, Runnable first, Runnable second) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Integer> written = new CompletableFuture<>();
        Future<?> firstWriter = threads.submit(() -> {
            try {
                transactions.executeWithoutResult(status -> {
                    first.run();
                    written.complete(backend());
                    await(release);
                });
            } catch (RuntimeException | AssertionError failure) {
                written.completeExceptionally(failure);
                throw failure;
            }
        });
        try {
            int firstBackend = written.get(30, SECONDS);
            Callable<Throwable> secondWriter = () -> {
                try {
                    second.run();
                    return null;
                } catch (RuntimeException failure) {
                    return failure;
                }
            };
            Future<Throwable> outcome = threads.submit(secondWriter);
            awaitASessionBlockedBy(firstBackend, outcome);
            release.countDown();
            firstWriter.get(30, SECONDS);
            return outcome;
        } finally {
            release.countDown();
        }
    }

    private void awaitASessionBlockedBy(int backend, Future<Throwable> contender) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            assertThat(contender.isDone())
                    .as("the second writer must wait for the first transaction")
                    .isFalse();
            Integer blocked = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                    Integer.class,
                    backend);
            if (blocked != null && blocked > 0) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The second writer never waited on the first writer's lock");
    }

    /** Waits until the session that {@code waiter} names waits for the session {@code blocker}. */
    private void awaitBlockedBy(AtomicInteger waiter, int blocker, Future<Throwable> contender)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            assertThat(contender.isDone())
                    .as("the contender must wait for the lock")
                    .isFalse();
            if (waiter.get() != 0
                    && Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, blocker, waiter.get()))) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The contender never waited for the expected session");
    }

    private int backend() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    private static Callable<Throwable> failureOf(Runnable work) {
        return () -> {
            try {
                work.run();
                return null;
            } catch (RuntimeException failure) {
                return failure;
            }
        };
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, SECONDS)) throw new AssertionError("The test never released the first writer");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
