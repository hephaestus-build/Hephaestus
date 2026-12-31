package de.tum.cit.aet.hephaestus.work.integrations.outline.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.GroupAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.PersonAccess;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.WithOutline;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineAccessSourceSync.Listed;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Why people can open a collection: what is stored, and who is told. The list explains access. Who may read a
 * document is decided elsewhere, and no test here opens one through the list.
 */
@WithOutline
class OutlineAccessSourceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String WRITERS = "group-writers";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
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
    private OutlineAccessSourceSync sync;

    @Autowired
    private List<RestrictedRowRepair> repairs;

    private Workspace workspace;
    private Connection connection;
    private OutlineCollection collection;
    private User reader;
    private User peer;
    private User stranger;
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
        collection = collections
                .findByWorkspaceIdAndConnectionIdAndCollectionId(
                        workspace.getId(), connection.getId(), document.getCollectionId())
                .orElseThrow();
        readerSubject = identities.findActiveByAccountId(accountId(reader)).stream()
                .filter(link -> team().equals(link.getProviderTeamId()))
                .map(Identity::getProviderUserKey)
                .findFirst()
                .orElseThrow();
        peerLink = link(peer, "peer-subject");
    }

    @Test
    void shouldStoreOnlyPeopleWhoLinkedOutlineAndShowThemToSomebodyWhoCanOpenTheCollection() {
        assertThat(store(everybody())).isTrue();

        assertThat(subjects("$.people[*].subject")).containsExactly(readerSubject, "peer-subject", readerSubject);
        assertThat(subjects("$.people[*].group")).containsExactly(null, WRITERS, WRITERS);
        assertThat(subjects("$.groups[*].name")).containsExactly("Writers");
        assertThat(stored()).contains("\"everyone\": \"read\"").doesNotContain("unlinked");

        String members = read("/work/outline/collections/" + collection.getId() + "/members", as(reader));
        assertThat(keys(members, "$.content[*].person.key"))
                .containsExactlyInAnyOrder(memberKey(reader), memberKey(peer));
        assertThat(keys(members, peerPath() + ".accessSources[*].groupId")).containsExactly(WRITERS);
        assertThat(keys(members, peerPath() + ".accessSources[*].permission.name"))
                .containsExactly("View only");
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
            assertThat(peers).doesNotContain(collection.getId().toString()).doesNotContain(WRITERS);
        }
    }

    @Test
    void shouldSayThatTheMembersAreNotVisibleWithoutAListAndWithAnOldOne() {
        String members = "/work/outline/collections/" + collection.getId() + "/members";
        refused(members, as(reader), 403);

        store(everybody());
        read(members, as(reader));

        jdbc.update(
                "UPDATE outline_collection SET access_sources_listed_at = now() - interval '8 days' WHERE id = ?",
                collection.getId());
        refused(members, as(reader), 403);
        assertThat(keys(read("/work/outline/groups", as(reader)), "$[*].id")).isEmpty();
    }

    @Test
    void shouldNotStoreSomebodyWhoWasErasedOrWhoUnlinkedWhileOutlineWasAsked() {
        var erased = link(member("outline-erased"), "erased-subject");
        var gone = link(member("outline-gone"), "gone-subject");
        var listed = new Listed(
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

        assertThat(subjects("$.people[*].subject")).containsExactly(readerSubject);
    }

    /** A restored list is older than the erasure. The peer is only in a group; the team of the restriction decides. */
    @Test
    void shouldTakeAnErasedPersonOutOfARestoredListAndKeepTheSameSubjectOfAnotherTeam() {
        store(everybody());
        restrict(peerLink, "peer-subject", "another-team");
        repairs.forEach(RestrictedRowRepair::repairAll);
        assertThat(subjects("$.people[*].subject")).containsExactly(readerSubject, "peer-subject", readerSubject);

        restrict(peerLink, "peer-subject", team());
        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", connection.getId());
        repairs.forEach(RestrictedRowRepair::repairAll);

        assertThat(subjects("$.people[*].subject")).containsExactly(readerSubject, readerSubject);
        assertThat(subjects("$.groups[*].id")).containsExactly(WRITERS);
    }

    @Test
    void shouldTakeAPersonOutOfTheStoredListWhenTheyUnlinkOutline() {
        store(everybody());
        long version = version();

        accounts.unlinkIdentity(accountId(peer), peerLink.getId());

        assertThat(subjects("$.people[*].subject")).containsExactly(readerSubject, readerSubject);
        assertThat(subjects("$.groups[*].id")).containsExactly(WRITERS);
        assertThat(version()).isGreaterThan(version);
        assertThat(keys(
                        read("/work/outline/collections/" + collection.getId() + "/members", as(reader)),
                        "$.content[*].person.key"))
                .containsExactly(memberKey(reader));
    }

    @Test
    void shouldForgetTheListWhenTheCollectionIsPausedAndStoreNoneWhileItIs() {
        var before = collection.selection();
        store(everybody());

        var paused = collections.findById(collection.getId()).orElseThrow();
        paused.setState(MirrorState.PAUSED);
        collections.saveAndFlush(paused);
        assertThat(stored()).isNull();
        assertThat(sync.store(grant(), before, "read", everybody())).isFalse();

        paused.setState(MirrorState.ENABLED);
        collections.saveAndFlush(paused);
        assertThat(stored()).isNull();
    }

    /** The reader directly and in the group, the peer in the group, and two people who did not link Outline. */
    private Listed everybody() {
        return new Listed(
                new CollectionAccess(
                        List.of(
                                new PersonAccess(readerSubject, "read_write"),
                                new PersonAccess("unlinked-one", "read")),
                        List.of(new GroupAccess(WRITERS, "Writers", "read"))),
                Map.of(WRITERS, List.of("peer-subject", readerSubject, "unlinked-two")));
    }

    private void restrict(Identity identity, String subject, String team) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES(?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                identity.getProviderId(),
                subject,
                team);
    }

    private boolean store(Listed listed) {
        var current = collections.findById(collection.getId()).orElseThrow();
        return sync.store(grant(), current.selection(), "read", listed);
    }

    private Outline.Access grant() {
        return outline.access(workspace.getId(), connection.getId()).orElseThrow();
    }

    private String team() {
        return Objects.requireNonNull(connection.getProviderAccountId());
    }

    private String stored() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT access_sources::text FROM outline_collection WHERE id = ?", String.class, collection.getId()));
    }

    private List<String> subjects(String path) {
        return JsonPath.read(stored(), path);
    }

    private long version() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT version FROM outline_collection WHERE id = ?", Long.class, collection.getId()));
    }

    private User member(String login) {
        var user = persistUser(login);
        ensureMembership(workspace, user, WorkspaceRole.MEMBER);
        return user;
    }

    /** A person who signed in and linked this account of the connection's Outline team. */
    private Identity link(User user, String subject) {
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        if (account.getStatus() == Account.Status.UNCLAIMED) {
            account.claim();
            account = accountRepository.saveAndFlush(account);
        }
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseThrow();
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(team());
        link.setLinkedVia(Identity.LinkedVia.ROSTER);
        return identities.saveAndFlush(link);
    }

    private String peerPath() {
        return "$.content[?(@.person.key=='" + memberKey(peer) + "')]";
    }

    private String memberKey(User user) {
        return "member." + accountId(user);
    }

    private Consumer<HttpHeaders> as(User user) {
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
