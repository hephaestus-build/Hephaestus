package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.PersonAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter.OutlineData;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.OutlineCollectionAdminService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentUsers.Memberships;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.WithOutline;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Why people can open a collection: what is stored, and who is told. The list explains access. Who may read a
 * document is decided elsewhere, and no test here opens one through the list.
 */
@WithOutline
class OutlineMembershipIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String WRITERS = "group-writers";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private AccountService accounts;

    @Autowired
    private Outline outline;

    @Autowired
    private OutlineMembershipSync sync;

    @Autowired
    private List<RestrictedRowRepair> repairs;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    private Workspace workspace;
    private Connection connection;
    private OutlineCollection collection;
    private OutlineDocumentSnapshot listedDocument;
    private ProviderUser reader;
    private ProviderUser peer;
    private ProviderUser stranger;
    private String readerSubject;
    private Identity peerLink;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace(
                "outline-people", "Outline people", "outline-people", AccountType.ORG, persistUser("outline-owner"));
        reader = member("outline-reader");
        peer = member("outline-peer");
        stranger = member("outline-stranger");
        connection = OutlineTestFixtures.connection(connections, workspace);
        var document = OutlineTestFixtures.listed(
                beans, connection, accountId(reader), OutlineTestFixtures.document(documents, connection));
        listedDocument = OutlineDocumentSnapshot.of(document);
        collection = OrganizationJobs.workspace(workspace.getId())
                .call(() -> collections
                        .findByWorkspaceIdAndConnectionIdAndCollectionId(
                                workspace.getId(), connection.getId(), document.getCollectionId())
                        .orElseThrow());
        readerSubject = identities.findActiveByAccountId(accountId(reader)).stream()
                .filter(link -> team().equals(link.getProviderTeamId()))
                .map(Identity::getProviderUserKey)
                .findFirst()
                .orElseThrow();
        peerLink = link(peer, "peer-subject");
    }

    @Test
    void postgresRejectsAnotherWorkspacesCollectionDespiteItsValidConnection() {
        var other =
                createWorkspace("outline-other", "Other", "outline-other", AccountType.ORG, persistUser("other-owner"));
        var source = OutlineTestFixtures.connection(connections, other);
        var foreign = new OutlineCollection();
        foreign.setWorkspaceId(other.getId());
        foreign.setConnectionId(source.getId());
        foreign.setCollectionId("foreign");
        assertThatThrownBy(() -> inWorkspace(() -> collections.saveAndFlush(foreign)))
                .rootCause()
                .isInstanceOf(PSQLException.class)
                .hasMessageContaining("row-level security policy for table \"collection\"");
    }

    @Test
    void shouldStoreOnlyPeopleWhoLinkedOutlineAndShowThemToSomebodyWhoCanOpenTheCollection() {
        link(stranger, "unlinked-one", "https://docs.example.com");
        assertThat(store(everybody())).isTrue();

        assertThat(subjects()).containsExactly(readerSubject, "peer-subject", readerSubject);
        assertThat(groups()).containsExactly(WRITERS);
        assertThat(inWorkspace(() -> jdbc.queryForList(
                        "SELECT permission FROM outline.collection WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace.getId(),
                        collection.getId())))
                .containsExactly("read");

        String members = read("/work/outline/collections/" + collection.getId() + "/members", as(reader));
        assertThat(keys(members, "$.content[*].person.key"))
                .containsExactlyInAnyOrder(memberKey(reader), memberKey(peer));
        assertThat(keys(members, peerPath() + ".accessSources[*].groupId")).containsExactly(WRITERS);
        assertThat(keys(members, peerPath() + ".accessSources[*].permission.name"))
                .containsExactly("View only");
        assertThat(keys(members, peerPath() + ".person.accounts[?(@.reference.origin.provider=='OUTLINE')].key"))
                .as("the link and the entry of the collection are one account")
                .containsExactly("outline.account.identity:" + peerLink.getId());
        assertThat(members).doesNotContain("total");
        assertThat(keys(read("/work/outline/groups", as(reader)), "$[*].id")).containsExactly(WRITERS);
        assertThat(keys(read("/work/outline/groups/" + WRITERS + "/members", as(reader)), "$.content[*].person.key"))
                .containsExactlyInAnyOrder(memberKey(reader), memberKey(peer));
        String own = read("/work/outline/memberships?person=me", as(reader));
        assertThat(keys(own, "$[*].collections[*].id"))
                .containsExactly(
                        collection.getId().toString(), collection.getId().toString());
        assertThat(keys(own, "$[*].collections[*].permission.code")).containsExactlyInAnyOrder("read_write", "read");
        assertThat(keys(own, "$[*].groupIds[*]")).containsExactly(WRITERS);
    }

    /** Also not an admin: the workspace owner cannot open the collection in Outline. */
    @Test
    void shouldNotMentionACollectionOrItsGroupsToSomebodyWhoCannotOpenIt() {
        store(everybody());

        for (Consumer<HttpHeaders> who : List.of(as(stranger), owner())) {
            refused("/work/outline/collections/" + collection.getId() + "/members", who, 404);
            refused("/work/outline/groups/" + WRITERS + "/members", who, 404);
            assertThat(keys(read("/work/outline/groups", who), "$[*].id")).isEmpty();
            String peers = read("/work/outline/memberships?person=" + memberKey(peer), who);
            assertThat(JsonPath.<List<?>>read(peers, "$[*].collections[*]")).isEmpty();
            assertThat(keys(peers, "$[*].groupIds[*]")).isEmpty();
        }
    }

    @Test
    void shouldSayThatTheMembersAreNotVisibleWithoutAListAndWithAnOldOne() {
        String members = "/work/outline/collections/" + collection.getId() + "/members";
        refused(members, as(reader), 403);

        store(everybody());
        read(members, as(reader));

        inWorkspace(() -> jdbc.update(
                "UPDATE outline.collection SET memberships_synced_at = now() - interval '8 days' WHERE workspace_id=? AND id=?",
                workspace.getId(),
                collection.getId()));
        refused(members, as(reader), 403);
        assertThat(keys(read("/work/outline/groups", as(reader)), "$[*].id")).isEmpty();
    }

    @Test
    void shouldGiveAHiddenMemberOneOutlineAccountOnTheirOwnPage() {
        store(everybody());
        webTestClient
                .patch()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/people/" + memberKey(peer))
                .headers(owner())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"hidden\":true}")
                .exchange()
                .expectStatus()
                .isNoContent();

        assertThat(keys(read("/people/me", as(peer)), "$.accounts[?(@.reference.origin.provider=='OUTLINE')].key"))
                .containsExactly("outline.account.identity:" + peerLink.getId());
    }

    @Test
    void shouldShowNoCollectionAndNoGroupAfterTheConnectionEnds() {
        store(everybody());

        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", connection.getId());

        refused("/work/outline/collections/" + collection.getId() + "/members", as(reader), 404);
        refused("/work/outline/groups/" + WRITERS + "/members", as(reader), 404);
        assertThat(keys(read("/work/outline/groups", as(reader)), "$[*].id")).isEmpty();
        assertThat(read("/work/outline/memberships?person=me", as(reader))).doesNotContain(WRITERS);
    }

    @Test
    void shouldNotStoreSomebodyWhoWasErasedOrWhoUnlinkedWhileOutlineWasAsked() {
        var erased = link(member("outline-erased"), "erased-subject");
        var gone = link(member("outline-gone"), "gone-subject");
        var listed = new Memberships(
                new CollectionAccess(
                        List.of(
                                new PersonAccess(readerSubject, "read"),
                                new PersonAccess("erased-subject", "read"),
                                new PersonAccess("gone-subject", "read")),
                        List.of()),
                Map.of());
        restrict(erased, "erased-subject", team());
        accounts.unlinkIdentity(
                Objects.requireNonNull(gone.getAccount().getId()), Objects.requireNonNull(gone.getId()));

        assertThat(store(listed)).isTrue();

        assertThat(subjects()).containsExactly(readerSubject);
    }

    /** A restored list is older than the erasure. The peer is only in a group; the team of the restriction decides. */
    @Test
    void shouldTakeAnErasedPersonOutOfARestoredListAndKeepTheSameSubjectOfAnotherTeam() {
        store(everybody());
        restrict(peerLink, "peer-subject", "another-team");
        repairs.forEach(RestrictedRowRepair::repairAll);
        assertThat(subjects()).containsExactly(readerSubject, "peer-subject", readerSubject);

        restrict(peerLink, "peer-subject", team());
        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", connection.getId());
        repairs.forEach(RestrictedRowRepair::repairAll);

        assertThat(subjects()).containsExactly(readerSubject, readerSubject);
        assertThat(groups()).containsExactly(WRITERS);
    }

    @Test
    void shouldExportAndEraseOnlyTheSubjectsOwnMembershipsWhenTheConnectionEnded() {
        assertThat(store(everybody())).isTrue();
        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", connection.getId());
        var scope = new PersonScope(
                accountId(peer),
                List.of(new PersonIdentity(peerLink.getServerId(), "peer-subject", team())),
                List.of());
        var store = beans.getBean(OutlineData.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("outline.group_membership"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            var selected = store.select(scope);
            assertThat(store.export(selected, scope)).singleElement().satisfies(row -> {
                assertThat(row.path("group_id").asString()).isEqualTo(WRITERS);
                assertThat(row.path("connection_id").asLong()).isEqualTo(connection.getId());
            });
            assertThat(store.erase(selected, scope)).isOne();
            assertThat(store.select(scope).rows()).isEmpty();
        });
        assertThat(subjects()).containsExactly(readerSubject, readerSubject);
    }

    @Test
    void shouldRemoveOnlyTheUnlinkedIdentityFromAllThreeTables() {
        var listed = everybody();
        var membership = new Memberships(
                new CollectionAccess(
                        List.of(new PersonAccess(readerSubject, "read"), new PersonAccess("peer-subject", "read")),
                        listed.access().groups()),
                listed.groupMembers());
        var users = List.of(new DocumentUser(readerSubject, false), new DocumentUser("peer-subject", false));
        var stamped = OrganizationJobs.workspace(workspace.getId())
                .call(() -> sync.store(
                        grant(),
                        collection.selection(),
                        collections.databaseNow(),
                        membership,
                        Map.of(listedDocument, users)));
        assertThat(stamped.orElseThrow()).containsExactly(listedDocument.id());
        assertThat(subjects()).containsExactly(readerSubject, "peer-subject", "peer-subject", readerSubject);
        assertThat(documentUsers()).containsExactlyInAnyOrder(readerSubject, "peer-subject");

        accounts.unlinkIdentity(accountId(peer), peerLink.getId());

        assertThat(documentUsers()).containsExactly(readerSubject);
        assertThat(subjects()).containsExactly(readerSubject, readerSubject);
        assertThat(groups()).containsExactly(WRITERS);
        assertThat(keys(
                        read("/work/outline/collections/" + collection.getId() + "/members", as(reader)),
                        "$.content[*].person.key"))
                .containsExactly(memberKey(reader));
    }

    @Test
    void shouldForgetTheListWhenTheCollectionIsPausedAndStoreNoneWhileItIs() {
        OrganizationJobs.workspace(workspace.getId()).run(this::checkPauseAndResume);
    }

    private void checkPauseAndResume() {
        var before = collection.selection();
        store(everybody());

        var admin = beans.getBean(OutlineCollectionAdminService.class);
        admin.updateState(workspace.getId(), connection.getId(), collection.getCollectionId(), MirrorState.PAUSED);
        assertThat(groups()).isEmpty();
        assertThat(subjects()).isEmpty();
        assertThat(sync.store(grant(), before, collections.databaseNow(), everybody(), Map.of())
                        .isPresent())
                .isFalse();

        admin.updateState(workspace.getId(), connection.getId(), collection.getCollectionId(), MirrorState.ENABLED);
        assertThat(groups()).isEmpty();
        assertThat(subjects()).isEmpty();
    }

    /** The reader directly and in the group, the peer in the group, and two people who did not link Outline. */
    private Memberships everybody() {
        return new Memberships(
                new CollectionAccess(
                        List.of(
                                new PersonAccess(readerSubject, "read_write"),
                                new PersonAccess("unlinked-one", "read")),
                        List.of(new GroupAccess(WRITERS, "Writers", "read"))),
                Map.of(WRITERS, List.of("peer-subject", readerSubject, "unlinked-two")));
    }

    private void restrict(Identity identity, String subject, String team) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES(?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                identity.getServerId(),
                subject,
                team);
    }

    private boolean store(Memberships listed) {
        return OrganizationJobs.workspace(workspace.getId()).call(() -> {
            var current = collections
                    .findByWorkspaceIdAndId(workspace.getId(), collection.getId())
                    .orElseThrow();
            return sync.store(grant(), current.selection(), collections.databaseNow(), listed, Map.of())
                    .isPresent();
        });
    }

    private Outline.Access grant() {
        return outline.access(workspace.getId(), connection.getId()).orElseThrow();
    }

    private String team() {
        return Objects.requireNonNull(connection.getProviderAccountId());
    }

    private <T> T inWorkspace(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            return read.get();
        }));
    }

    private List<String> subjects() {
        return inWorkspace(() -> jdbc.queryForList("""
                SELECT i.provider_user_key FROM (
                    SELECT workspace_id,collection_id,identity_id,NULL::text AS group_id,id FROM outline.collection_membership
                    UNION ALL
                    SELECT g.workspace_id,g.collection_id,m.identity_id,m.group_id,m.id
                    FROM outline.group_membership m JOIN outline.collection_group_membership g USING(workspace_id,connection_id,group_id)
                ) m JOIN identity i ON i.id=m.identity_id WHERE m.workspace_id=? AND m.collection_id=?
                ORDER BY m.group_id NULLS FIRST,m.id
                """, String.class, workspace.getId(), collection.getId()));
    }

    private List<String> documentUsers() {
        // Count stored grants even when the account link is no longer active.
        return inWorkspace(
                () -> jdbc.queryForList("""
                SELECT i.provider_user_key FROM outline.document_user u JOIN identity i ON i.id=u.identity_id
                WHERE u.workspace_id=? AND u.connection_id=? AND u.document_id=?
                """, String.class, workspace.getId(), connection.getId(), listedDocument.id()));
    }

    private List<String> groups() {
        return inWorkspace(() -> jdbc.queryForList(
                "SELECT group_id FROM outline.collection_group_membership WHERE workspace_id=? AND collection_id=?",
                String.class,
                workspace.getId(),
                collection.getId()));
    }

    @Test
    void shouldLeaveWorkspaceMembershipUnchangedWhenALinkedPersonAppearsInAGroup() {
        var visitor = persistUser("outline-visitor");
        link(visitor, "unlinked-two");
        assertThat(store(everybody())).isTrue();
        assertThat(subjects()).contains("unlinked-two");
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(visitor)))
                .isEmpty();
        refused("/work/outline/groups", as(visitor), 404);
    }

    @Test
    void shouldHideMembershipsFromAnotherWorkspaceEvenWithoutAQueryFilter() {
        assertThat(store(everybody())).isTrue();
        var other = createWorkspace(
                "outline-other", "Other workspace", "outline-other", AccountType.ORG, persistUser("another-owner"));
        var tables = List.of(
                "collection",
                "\"group\"",
                "collection_membership",
                "group_membership",
                "collection_group_membership",
                "document_user");
        for (var table : tables) {
            assertThat(rowsVisibleTo(workspace, table)).as(table).isNotEmpty();
            assertThat(rowsVisibleTo(other, table)).as(table).isEmpty();
        }
    }

    private List<Long> rowsVisibleTo(Workspace owner, String table) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(owner.getId());
            return jdbc.queryForList(
                    "SELECT id FROM outline." + table + " WHERE connection_id=?", Long.class, connection.getId());
        }));
    }

    private ProviderUser member(String login) {
        var user = persistUser(login);
        ensureMembership(workspace, user, WorkspaceRole.MEMBER);
        return user;
    }

    /** A person who signed in and linked this account of the connection's Outline team. */
    private Identity link(ProviderUser user, String subject) {
        return link(user, subject, "https://wiki.example.com");
    }

    private Identity link(ProviderUser user, String subject, String server) {
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        if (account.getStatus() == Account.Status.UNCLAIMED) {
            account.claim();
            account = accountRepository.saveAndFlush(account);
        }
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, server)
                .orElseGet(() ->
                        gitProviderRepository.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, server)));
        var link = new Identity();
        link.setAccount(account);
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(team());
        link.setLinkedVia(Identity.LinkedVia.ROSTER);
        return identities.saveAndFlush(link);
    }

    private String peerPath() {
        return "$.content[?(@.person.key=='" + memberKey(peer) + "')]";
    }

    private String memberKey(ProviderUser user) {
        return "member." + accountId(user);
    }

    private Consumer<HttpHeaders> as(ProviderUser user) {
        long account = accountId(user);
        return headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account);
    }

    private Consumer<HttpHeaders> owner() {
        long account = ownerOf(workspace);
        return headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account);
    }

    private static List<String> keys(String body, String path) {
        return JsonPath.read(body, path);
    }

    private String read(String path, Consumer<HttpHeaders> who) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                .headers(who)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void refused(String path, Consumer<HttpHeaders> who, int status) {
        webTestClient
                .get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                .headers(who)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }
}
