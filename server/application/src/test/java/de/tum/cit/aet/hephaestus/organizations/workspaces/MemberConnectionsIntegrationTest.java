package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ConnectionMembersDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Two connections and an invitation can each hold a membership, and each takes back only what it gave. */
class MemberConnectionsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String MEMBERS = "/workspaces/{slug}/connections/{id}/members";

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private MemberConnections sources;

    @Autowired
    private MembershipByLink links;

    @Autowired
    private MembershipRoster toolRoster;

    @Autowired
    private ProviderMembers provider;

    @Autowired
    private ProviderSyncLocks locks;

    @Autowired
    private ProviderUninstalls uninstalls;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();
    private TransactionTemplate transactions;
    private Workspace workspace;
    private long id;
    private long owner;
    /** The connection that also sets roles. */
    private long roster;
    /** A connection that an admin added later. */
    private long added;

    private ProviderUser alex;
    private ProviderUser sam;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(transactionManager);
        String slug = "sources-" + UUID.randomUUID().toString().substring(0, 8);
        workspace = workspaces.save(Workspace.create(slug, "Course", slug, AccountType.ORG));
        id = workspace.getId();
        owner = Objects.requireNonNull(persistAccount("Owner").getId());
        workspaceMembershipService.createMembership(workspace, owner, WorkspaceRole.OWNER);
        connectActivitySource(workspace, ensureGitHubProvider());
        connectActivitySource(workspace, ensureGitLabProvider());
        roster = connection("GITHUB");
        added = connection("GITLAB");
        WorkspaceTestFixtures.designate(workspace, roster);
        alex = persistUser("alex-" + slug);
        sam = persistUser("sam-" + slug);
    }

    @Test
    void shouldAdmitNobodyFromAnAddedConnectionUntilAnAdminTurnsItOn() {
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));
        assertThat(memberships.findCurrentAccountIds(id)).containsExactly(owner);

        assertThat(patch(added, true, owner, HttpStatus.OK).enabled()).isTrue();
        assertThat(patch(added, true, owner, HttpStatus.OK).enabled()).isTrue();
        complete(added, Map.of(alex, ProviderMembers.Role.ADMIN));

        // A role at the provider gives no role here through an added connection.
        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(read(added, owner).setsRoles()).isFalse();
        assertThat(read(roster, owner).setsRoles()).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id=? AND entity_type='MEMBER_CONNECTION'"
                                + " AND entity_id=?",
                        Integer.class,
                        id,
                        Long.toString(added)))
                .isEqualTo(1);
    }

    @Test
    void shouldKeepAMemberWhileOneOfTwoConnectionsListsThem() {
        turnOn(added);
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));
        assertThat(read(roster, owner).onlyThroughThis()).isEqualTo(1);
        assertThat(read(added, owner).onlyThroughThis()).isZero();

        complete(roster, Map.of());
        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).isEmpty();

        one(added, alex, null);
        assertThat(roleOf(alex)).isEmpty();
        assertThat(memberships.findStandingRole(id, owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldEndOnlyWhatAConnectionGaveWhenAnAdminTurnsItOff() {
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER));

        var off = patch(added, false, owner, HttpStatus.OK);

        assertThat(off.enabled()).isFalse();
        assertThat(off.onlyThroughThis()).isZero();
        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).isEmpty();
        complete(added, Map.of(sam, ProviderMembers.Role.MEMBER));
        assertThat(roleOf(sam)).isEmpty();

        turnOn(added);
        complete(added, Map.of(sam, ProviderMembers.Role.MEMBER));
        assertThat(roleOf(sam)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldLowerAnAdminOfTheProviderWhomOnlyAnotherConnectionStillLists() {
        turnOn(added);
        complete(roster, Map.of(alex, ProviderMembers.Role.ADMIN, sam, ProviderMembers.Role.ADMIN));
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        assertThat(roleOf(alex)).contains(WorkspaceRole.ADMIN);
        workspaceRole(sam, WorkspaceRole.ADMIN, RoleSource.PERSON);

        patch(roster, false, owner, HttpStatus.OK);

        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).as("a role that a person gave").contains(WorkspaceRole.ADMIN);
    }

    @Test
    void shouldLetAnInvitationHoldAMembershipBesideAConnection() {
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        transactions.executeWithoutResult(status -> {
            workspaces.findByIdForUpdate(id);
            assertThat(links.join(id, accountId(alex))).isFalse();
        });

        complete(roster, Map.of());

        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).isEmpty();
        workspaceMembershipService.leave(id, accountId(alex));
        assertThat(memberships
                        .findByWorkspace_IdAndId_AccountId(id, accountId(alex))
                        .orElseThrow()
                        .isJoinedDirectly())
                .isFalse();
    }

    @Test
    void shouldRemoveNobodyWhenAReadingIsIncomplete() {
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));

        apply(added, Set.of(sam), new ProviderMembers.Incomplete(Set.of(sam.getId()), Set.of(sam.getId())));

        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldLeaveOutAPersonWhoLeftByThemselves() {
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        workspaceMembershipService.leave(id, accountId(alex));
        assertThat(sources.preview(id, List.of(identity(alex), identity(sam))))
                .isEqualTo(new MemberConnections.Preview(2, 0));

        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));

        assertThat(roleOf(alex)).isEmpty();
        assertThat(roleOf(sam)).contains(WorkspaceRole.MEMBER);
    }

    @Test
    void shouldCountEachPersonOnceBeforeTheyJoinWithoutMakingAnAccount() {
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));

        assertThat(sources.preview(id, List.of(identity(alex), identity(sam), identity(sam))))
                .isEqualTo(new MemberConnections.Preview(2, 1));
        assertThat(sources.preview(id, List.of())).isEqualTo(new MemberConnections.Preview(0, 0));

        assertThat(identityOwner(sam)).isEmpty();
        assertThat(roleOf(sam)).isEmpty();
    }

    @Test
    void shouldEndWhatAnEndedConnectionGaveAndKeepItsChoiceForAReconnect() {
        turnOn(added);
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.ADMIN));
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));

        assertThat(uninstalls.record(
                        id,
                        IntegrationKind.GITHUB,
                        roster,
                        Long.toString(id),
                        "PROVIDER_UNINSTALLED",
                        UUID.randomUUID().toString(),
                        "test"))
                .isTrue();

        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).isEmpty();
        assertThat(memberships.findStandingRole(id, owner)).contains(WorkspaceRole.OWNER);
        assertThat(sources.of(id)).containsExactlyInAnyOrder(roster, added);
        assertThat(sources.read(id, roster).onlyThroughThis()).isZero();
        // It can be turned off after its end, but not on again.
        patch(roster, false, owner, HttpStatus.OK);
        request(roster, true, owner).expectStatus().isEqualTo(HttpStatus.CONFLICT);
        assertThat(sources.of(id)).containsExactly(added);
    }

    @Test
    void shouldMoveEveryMembershipWhenAnotherConnectionToTheSameAccountTakesOver() {
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER));

        transactions.executeWithoutResult(status -> sources.replace(id, roster, added));

        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(sources.of(id)).containsExactly(added);
        assertThat(sources.read(id, added).onlyThroughThis()).isEqualTo(1);
    }

    @Test
    void shouldChangeNothingWhenAnAccountThatWouldLeaveIsBusy() throws Exception {
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER, sam, ProviderMembers.Role.MEMBER));
        long busy = accountId(sam);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    jdbc.execute((Connection connection) -> {
                        connection.setAutoCommit(false);
                        try (var lock = connection.prepareStatement("SELECT id FROM account WHERE id=? FOR UPDATE")) {
                            lock.setLong(1, busy);
                            lock.executeQuery().close();
                            held.countDown();
                            release.await(20, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            connection.rollback();
                        }
                        return null;
                    });
                })));
        try {
            assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();
            request(added, false, owner).expectStatus().isEqualTo(HttpStatus.CONFLICT);
        } finally {
            release.countDown();
        }
        holder.get(20, TimeUnit.SECONDS);
        assertThat(sources.of(id)).contains(added);
        assertThat(roleOf(alex)).contains(WorkspaceRole.MEMBER);
        assertThat(roleOf(sam)).contains(WorkspaceRole.MEMBER);

        patch(added, false, owner, HttpStatus.OK);
        assertThat(roleOf(sam)).isEmpty();
    }

    @Test
    void shouldAdmitNobodyWhenASyncWaitsForAnAdminWhoTurnsTheConnectionOff() throws Exception {
        turnOn(added);
        var off = new CountDownLatch(1);
        var sync = CompletableFuture.runAsync(OrganizationJobs.capture(() -> {
            await(off);
            complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));
        }));
        transactions.executeWithoutResult(status -> {
            sources.change(id, added, false, owner);
            off.countDown();
            // The sync now waits for the workspace row that this transaction holds.
            waitForABlockedWriter();
        });
        sync.get(30, TimeUnit.SECONDS);

        assertThat(roleOf(alex)).isEmpty();
    }

    @Test
    void shouldKeepBothHoldsWhenTwoConnectionsSyncTogether() throws Exception {
        turnOn(added);
        var first = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER))));
        var second = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> complete(added, Map.of(alex, ProviderMembers.Role.MEMBER))));
        CompletableFuture.allOf(first, second).get(30, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList(
                        "SELECT connection_id FROM connection_member WHERE workspace_id=? AND account_id=?",
                        Long.class,
                        id,
                        accountId(alex)))
                .containsExactlyInAnyOrder(roster, added);
    }

    @Test
    void shouldRefuseAMemberAnotherWorkspaceAndAConnectionWithoutAMemberList() {
        complete(roster, Map.of(alex, ProviderMembers.Role.MEMBER));
        request(added, true, accountId(alex)).expectStatus().isForbidden();
        var other = createWorkspaceOf(persistAccount("Other owner").getId());
        client.patch()
                .uri(MEMBERS, other.getWorkspaceSlug(), added)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + ownerOf(other)))
                .bodyValue(Map.of("enabled", true))
                .exchange()
                .expectStatus()
                .isNotFound();
        client.patch()
                .uri(MEMBERS, workspace.getWorkspaceSlug(), added)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + owner))
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(sources.of(id)).containsExactly(roster);
    }

    /** Every way into a workspace says what holds the membership, so the end of a connection never leaves a doubt. */
    @Test
    void shouldNameAHoldForEveryWayToBecomeAMember() {
        jdbc.update("UPDATE connection SET sets_roles=false, people_can_join=false WHERE workspace_id=?", id);
        long linked = Objects.requireNonNull(persistAccount("Linked").getId());
        transactions.executeWithoutResult(status -> {
            workspaces.findByIdForUpdate(id);
            links.join(id, linked);
        });
        toolRoster.admitMembers(id, Map.of(identity(sam), "Sam"));
        turnOn(added);
        complete(added, Map.of(alex, ProviderMembers.Role.MEMBER));

        assertThat(memberships.findCurrentAccountIds(id)).hasSize(4);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM membership m WHERE workspace_id=? AND left_at IS NULL"
                                + " AND NOT joined_directly AND NOT EXISTS (SELECT FROM connection_member c"
                                + " WHERE (c.workspace_id, c.account_id) = (m.workspace_id, m.account_id))",
                        Integer.class,
                        id))
                .isZero();
        patch(added, false, owner, HttpStatus.OK);
        assertThat(memberships.findCurrentAccountIds(id)).hasSize(3);
    }

    private Workspace createWorkspaceOf(@Nullable Long account) {
        String slug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        var other = workspaces.save(Workspace.create(slug, "Other", slug, AccountType.ORG));
        workspaceMembershipService.createMembership(other, Objects.requireNonNull(account), WorkspaceRole.OWNER);
        return other;
    }

    private long connection(String kind) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM connection WHERE workspace_id=? AND kind=?", Long.class, id, kind));
    }

    private void turnOn(long connection) {
        transactions.executeWithoutResult(status -> sources.change(id, connection, true, owner));
    }

    private void complete(long connection, Map<ProviderUser, ProviderMembers.Role> roles) {
        var byId = roles.entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().getId(), Map.Entry::getValue));
        apply(connection, roles.keySet(), new ProviderMembers.Complete(byId));
    }

    private void one(long connection, ProviderUser user, ProviderMembers.@Nullable Role role) {
        apply(connection, Set.of(user), new ProviderMembers.One(user.getId(), Optional.ofNullable(role)));
    }

    private void apply(long connection, Set<ProviderUser> people, ProviderMembers.Update update) {
        transactions.executeWithoutResult(status -> provider.apply(
                locks.lockUsers(id, people.stream().map(ProviderUser::getId).toList())
                        .orElseThrow(),
                connection,
                update));
    }

    private Optional<WorkspaceRole> roleOf(ProviderUser user) {
        return identityOwner(user).flatMap(account -> memberships.findStandingRole(id, account));
    }

    private Optional<Long> identityOwner(ProviderUser user) {
        var actor = actor(user);
        return jdbc
                .queryForList(
                        "SELECT account_id FROM identity WHERE server_id=? AND provider_user_key=?",
                        Long.class,
                        actor.serverId(),
                        actor.providerUserKey())
                .stream()
                .flatMap(Stream::ofNullable)
                .findFirst();
    }

    private PersonIdentity identity(ProviderUser user) {
        var actor = actor(user);
        return new PersonIdentity(actor.serverId(), actor.providerUserKey(), null);
    }

    private void workspaceRole(ProviderUser user, WorkspaceRole role, RoleSource source) {
        jdbc.update(
                "UPDATE membership SET role=?, role_source=? WHERE workspace_id=? AND account_id=?",
                role.name(),
                source.name(),
                id,
                accountId(user));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void waitForABlockedWriter() {
        Awaitility.await()
                .atMost(20, TimeUnit.SECONDS)
                .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE cardinality(pg_blocking_pids(pid)) > 0)",
                        Boolean.class)));
    }

    private ConnectionMembersDTO read(long connection, long caller) {
        return Objects.requireNonNull(client.get()
                .uri(MEMBERS, workspace.getWorkspaceSlug(), connection)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionMembersDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private ConnectionMembersDTO patch(long connection, boolean enabled, long caller, HttpStatus expected) {
        return Objects.requireNonNull(request(connection, enabled, caller)
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(ConnectionMembersDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec request(long connection, boolean enabled, long caller) {
        return client.patch()
                .uri(MEMBERS, workspace.getWorkspaceSlug(), connection)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller))
                .bodyValue(Map.of("enabled", enabled))
                .exchange();
    }
}
