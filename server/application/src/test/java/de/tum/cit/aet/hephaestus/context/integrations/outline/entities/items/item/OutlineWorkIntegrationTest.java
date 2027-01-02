package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader.Position;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader.Query;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader.Team;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineListingFixture;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelations.Root;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.CacheControl;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@WithUser
@WithOutline
class OutlineWorkIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ITEMS = "/workspaces/outline-work/work/items";
    private static final String TITLE = "Recover a stalled export";
    private static final String BODY = "## Retry an export\n\nCheck the queue before you retry the export.";

    @Autowired
    private WebTestClient http;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    private void update(long workspace, String sql, Object... args) {
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            assertThat(fixtureRows.update(sql, args)).isPositive();
        });
    }

    @Autowired
    private ItemText itemText;

    @Autowired
    private ItemReaders itemReaders;

    @Autowired
    private SourceOperations operations;

    @Test
    void shouldShowTheDocumentAndCaptureItsTextOnlyForTheListedReader() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        // A review reads no work while the workspace has its practices off.
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        link(connection, accountId(peer), "peer");
        var id = listedDocument(connection);

        get("?type=outline.document", true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(id)
                .jsonPath("$.content[0].reference.title")
                .isEqualTo(TITLE)
                .jsonPath("$.content[0].reference.place.title")
                .isEqualTo("Runbooks");
        get("/" + id, true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.reference.title")
                .isEqualTo(TITLE)
                .jsonPath("$.revision")
                .isEqualTo("3");
        read("/documents/" + id, true)
                .expectStatus()
                .isOk()
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody()
                .jsonPath("$.work.item.reference.title")
                .isEqualTo(TITLE)
                .jsonPath("$.work.revision")
                .isEqualTo("3")
                .jsonPath("$.document.text")
                .isEqualTo(BODY);
        // Another member, an item of no tool and a malformed key all get the answer of an unreadable item.
        for (var refused :
                List.of(read("/documents/" + id, false), read("/documents/999999", true), read("/documents/x", true)))
            refused.expectStatus()
                    .isNotFound()
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("This work is unavailable.");
        get("?type=outline.document", false)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get("/" + id, false)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This work is unavailable.");

        var reader = new SourceOperations.Access(workspace.getId(), accountId(user), "review", "review", 1, "PERSONAL");
        var other = new SourceOperations.Access(workspace.getId(), accountId(peer), "review", "review", 1, "PERSONAL");
        OrganizationJobs.workspace(workspace.getId()).run(() -> checkEvidence(reader, other, id));
    }

    private void checkEvidence(SourceOperations.Access reader, SourceOperations.Access other, String id) {
        var snapshot = operations.capture(reader, id, null).orElseThrow();
        // The pin holds no words. Each part is read, and its access checked, when the Review opens it.
        assertThat(snapshot.sections()).isEmpty();
        assertThat(operations.permits(reader, id, snapshot.revision(), snapshot.dependencies()))
                .isTrue();
        assertThat(operations.capture(other, id, null)).isEmpty();
        assertThat(operations.permits(other, id, snapshot.revision(), snapshot.dependencies()))
                .isFalse();
    }

    private WebTestClient.ResponseSpec get(String path, boolean listed) {
        return request(ITEMS + path, listed);
    }

    private WebTestClient.ResponseSpec read(String path, boolean listed) {
        return request("/workspaces/outline-work/work/outline" + path, listed);
    }

    private WebTestClient.ResponseSpec request(String path, boolean listed) {
        var request = http.get().uri(path);
        if (listed) request.headers(TestAuthUtils.withCurrentUser());
        else request.headers(headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user"));
        return request.exchange();
    }

    private long link(Connection connection, long accountId, String subject) {
        var account = accountRepository.findById(accountId).orElseThrow();
        account.setAiChoice(AiChoice.CLOUD);
        account.setAiChoiceAt(Instant.now());
        accountRepository.saveAndFlush(account);
        var origin = Objects.requireNonNull(connection.getOrigin());
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, origin)
                .orElseGet(
                        () -> gitProviderRepository.save(new IdentityProvider(IdentityProviderType.OUTLINE, origin)));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(Objects.requireNonNull(connection.getProviderAccountId()));
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        return identities.saveAndFlush(identity).getId();
    }

    @Autowired
    private OutlineWorkReader reader;

    @Autowired
    private OutlineShelves shelves;

    @Autowired
    private OutlineReferences references;

    @Autowired
    private OutlineRelations relations;

    @Autowired
    private Outline sources;

    @Autowired
    private OutlineActivityRepository activity;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Test
    void shouldPageOnlyPermittedDatedOccurrencesAndReadTheSameRevisionInDetail() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        long mine = accountId(user);
        long theirs = accountId(peer);
        long space = workspace.getId();
        OrganizationJobs.workspace(space).run(() -> checkActivity(connection, mine, theirs));
    }

    private void checkActivity(Connection connection, long mine, long theirs) {
        long space = connection.getWorkspaceId();
        long writerLink = link(connection, mine, "writer");
        long peerLink = link(connection, theirs, "peer");
        var place = collection(connection);
        var now = collections.databaseNow();
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var revisions = List.of(
                new Revision(from.toString(), now.minusSeconds(1000), "writer"),
                new Revision(to.toString(), now.minusSeconds(500), "peer"),
                new Revision("future", now.plusSeconds(86400), "peer"));
        var item = publish(connection, place, "export", null, now, revisions);
        var source = connection.getId().toString();
        var range = new TimeRange(now.minusSeconds(172800), now);
        var all = new Query(space, mine, range, false, source, null, 20);
        var one = reads.measure(() -> reader.activity(all));
        assertThat(one.value()).singleElement().satisfies(entry -> {
            assertThat(entry.item()).isEqualTo(item);
            assertThat(entry.expectedRevision()).isEqualTo("3");
            assertThat(Objects.requireNonNull(entry.author()).id())
                    .isEqualTo(GitProviderRegistry.linkReferenceId(writerLink));
            assertThat(entry.counts()).containsExactlyInAnyOrderEntriesOf(Map.of("PUBLISHED", 1, "REVISED", 2));
            assertThat(entry.occurrences())
                    .extracting(SourceOccurrenceDTO::occurredAt)
                    .containsExactly(now.minusSeconds(500), now.minusSeconds(1000), range.from());
            assertThat(Objects.requireNonNull(entry.occurrences().getFirst().actor())
                            .id())
                    .isEqualTo(GitProviderRegistry.linkReferenceId(peerLink));
            assertThat(entry.occurrences().getLast().actor()).isNull();
        });
        var peers = new Team(Set.of(theirs), Set.of());
        var peerEdits = reader.activity(new Query(space, mine, range, false, source, null, 1, false, peers))
                .getFirst();
        assertThat(peerEdits.counts()).containsExactlyEntriesOf(Map.of("REVISED", 1));
        assertThat(Objects.requireNonNull(
                                Objects.requireNonNull(peerEdits.facts()).lastEditor())
                        .id())
                .isEqualTo(GitProviderRegistry.linkReferenceId(peerLink));
        assertThat(reader.activity(new Query(space, mine, range, true, source, null, 1, true, peers)))
                .isEmpty();
        var own = reader.activity(new Query(space, mine, range, true, null, null, 1))
                .getFirst();
        assertThat(own.counts()).containsExactlyInAnyOrderEntriesOf(Map.of("PUBLISHED", 1, "REVISED", 1));
        assertThat(reader.activity(new Query(
                                space,
                                mine,
                                new TimeRange(now.minusSeconds(1000), now.minusSeconds(500)),
                                false,
                                null,
                                null,
                                1))
                        .getFirst()
                        .counts())
                .containsExactlyEntriesOf(Map.of("REVISED", 1));
        assertThat(reader.activity(new Query(space, mine, range, false, "other", null, 1)))
                .isEmpty();
        assertThat(reader.activity(new Query(space, theirs, range, false, source, null, 1)))
                .isEmpty();
        var happened = reader.activity(space, mine, range.from(), range.to());
        assertThat(happened.incomplete()).isEmpty();
        assertThat(happened.events())
                .allSatisfy(event -> assertThat(event.item()).isEqualTo(item))
                .extracting(
                        event -> event.actor() == null ? null : event.actor().accountId(), event -> event.kind())
                // Outline does not say who clicked Publish, so a publication names nobody.
                .containsExactlyInAnyOrder(tuple(theirs, "REVISED"), tuple(mine, "REVISED"), tuple(null, "PUBLISHED"));
        assertThat(reader.activity(space, theirs, range.from(), range.to()).events())
                .isEmpty();
        // A list of readers that is too old proves nothing, so the missing documents are a gap and not a zero.
        update(
                space,
                "UPDATE outline.collection SET readers_synced_at=readers_synced_at-interval '9 hours' WHERE id=?",
                place.getId());
        var stale = reader.activity(space, mine, range.from(), range.to());
        assertThat(stale.events()).isEmpty();
        assertThat(stale.incomplete()).hasSize(1);
        update(
                space,
                "UPDATE outline.collection SET readers_synced_at=readers_synced_at+interval '9 hours' WHERE id=?",
                place.getId());
        assertThat(reader.forMember(space, theirs)).isEmpty();
        var visible = visible(item, mine);
        assertThat(reader.forMember(space, mine)).containsExactly(visible.origin());
        var document = reader.document(item, mine, visible, "3").orElseThrow();
        assertThat(document.history()).isEqualTo(one.value().getFirst().occurrences());
        assertThat(document.text()).isEqualTo(BODY);
        assertThat(document.revisions()).extracting(row -> row.id()).containsExactly(to.toString(), from.toString());
        assertThat(document.comments()).extracting(row -> row.body()).containsExactly("Opening", "Reply");
        assertThat(reader.comparison(space, mine, item.itemId(), from, to)).isPresent();
        assertThat(reader.comparison(space, mine, item.itemId(), from, UUID.randomUUID()))
                .isEmpty();
        assertThat(reader.comparison(space, theirs, item.itemId(), from, to)).isEmpty();
        assertThat(document.publishedAt()).isEqualTo(range.from());
        assertThat(document.author()).isEqualTo(own.author());
        assertThat(reader.document(item, mine, visible, "2")).isEmpty();
        assertThat(reader.document(item, theirs, visible, "3")).isEmpty();

        var child = publish(connection, place, "child", "export", now, revisions);
        var many = reads.measure(() -> reader.activity(all));
        assertThat(many.value())
                .extracting(entry -> entry.item().itemId())
                .containsExactly(child.itemId(), item.itemId());
        assertThat(many.cost().statements()).isEqualTo(one.cost().statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
        var next = new Position(now.minusSeconds(500), child.itemId());
        assertThat(reader.activity(new Query(space, mine, range, false, source, next, 1)))
                .isEqualTo(one.value());
        var roots = List.of(new Root(item, visible, "3"), new Root(child, visible(child, mine), "3"));
        var linked = relations.related(space, mine, roots);
        assertThat(linked).containsOnlyKeys(item.itemId(), child.itemId());
        assertThat(relations.related(space, theirs, roots)).isEmpty();

        var account = accountRepository.findById(theirs).orElseThrow();
        account.setAiChoice(AiChoice.NO_AI);
        accountRepository.saveAndFlush(account);
        assertThat(reader.activity(all)).allSatisfy(entry -> {
            assertThat(entry.counts()).containsExactlyInAnyOrderEntriesOf(Map.of("PUBLISHED", 1, "REVISED", 1));
            assertThat(entry.occurrences().getFirst().occurredAt()).isEqualTo(now.minusSeconds(1000));
        });
        assertThat(reader.comparison(space, mine, item.itemId(), from, to)).isEmpty();
        assertThat(reader.document(item, mine, visible, "3").orElseThrow().comments())
                .isEmpty();
        update(space, """
            DELETE FROM outline.revision WHERE revision_id=? AND workspace_id=? AND document_id=?
            """, from.toString(), space, Objects.requireNonNull(documents.mirrorId(item)));
        assertThat(reader.document(item, mine, visible, "3").orElseThrow().history())
                .extracting(SourceOccurrenceDTO::kind)
                .containsExactly("PUBLISHED");
        var childRef = visible(child, mine);
        var otherReader = new Query(space, theirs, range, false, source, null, 20);
        var previous = documents
                .findByWorkspaceIdAndId(space, Objects.requireNonNull(documents.mirrorId(child)))
                .orElseThrow();
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(space);
            OutlineTestFixtures.allow(jdbc, connection, previous, "peer");
        });
        assertThat(reader.document(child, theirs, childRef, "3")).isPresent();
        update(
                space,
                "UPDATE outline.document SET outline_revision=4,version=version+1 WHERE workspace_id=? AND id=?",
                space,
                Objects.requireNonNull(documents.mirrorId(child)));
        assertThat(reader.activity(all)).singleElement().satisfies(entry -> {
            assertThat(entry.item()).isEqualTo(item);
            assertThat(entry.counts()).containsExactlyEntriesOf(Map.of("PUBLISHED", 1));
        });
        assertThat(reader.activity(otherReader)).isEmpty();
        assertThat(reader.document(child, mine, childRef, "4")).isEmpty();
        assertThat(reader.document(child, theirs, childRef, "4")).isEmpty();

        var grant = sources.access(space, connection.getId()).orElseThrow();
        var current = OutlineDocumentSnapshot.of(documents
                .findByWorkspaceIdAndId(space, Objects.requireNonNull(documents.mirrorId(child)))
                .orElseThrow());
        OutlineListingFixture.refresh(beans, grant, place, current, List.of(new DocumentUser("writer", false)));
        assertThat(reader.activity(all))
                .hasSize(2)
                .filteredOn(entry -> entry.item().equals(child))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.expectedRevision()).isEqualTo("4");
                    assertThat(entry.counts()).containsExactlyEntriesOf(Map.of("PUBLISHED", 1));
                    assertThat(reader.document(child, mine, childRef, entry.expectedRevision()))
                            .isPresent();
                });
        assertThat(reader.activity(otherReader)).isEmpty();
        assertThat(reader.document(child, theirs, childRef, "4")).isEmpty();
        var stored = connections.findById(connection.getId()).orElseThrow();
        stored.setCredentials(null, credentials);
        connections.saveAndFlush(stored);
        assertThat(reader.activity(all)).isEmpty();
        assertThat(reader.forMember(space, mine)).isEmpty();
        assertThat(reader.document(item, mine, visible, "3")).isEmpty();
    }

    @Test
    void aDirectShareCountsWithoutRevealingItsCollectionOrOtherDocuments() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        var place = collection(connection);
        var now = collections.databaseNow();
        var caller = OrganizationJobs.workspace(workspace.getId());
        // The inaccessible hit sorts first. A limit before the permission check would hide the shared document.
        var other = publish(connection, place, "other", null, now, List.of());
        var shared = publish(connection, place, "shared", null, now, List.of());
        caller.run(() -> transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            for (var item : List.of(other, shared)) {
                itemText.stored(item, PartType.TEXT, "3", List.of(), Map.of("text", TITLE + "\n\n" + BODY));
            }
        }));
        var parts = caller.call(() ->
                itemReaders.bind(workspace.getId(), connection.getId(), accountId(user), ItemReaders.Purpose.VIEW));
        var kind = DocumentEvents.DOCUMENT.value();
        var byCollection = new ItemParts.Find(kind, "unboo", new ItemParts.Page(0, 10));
        caller.run(() -> assertThat(parts.find(byCollection).items()).hasSize(2));
        update(
                workspace.getId(),
                "UPDATE outline.collection SET permission=NULL WHERE workspace_id=? AND id=?",
                workspace.getId(),
                place.getId());
        update(
                workspace.getId(),
                "DELETE FROM outline.document_user WHERE workspace_id=? AND document_id=?",
                workspace.getId(),
                caller.call(() -> Objects.requireNonNull(documents.mirrorId(other))));

        var body = ItemParts.Address.item(kind, text(shared.itemId())).at("3");
        var search = new ItemParts.Find(kind, "queue", new ItemParts.Page(0, 1));
        caller.run(() -> {
            var result = parts.find(search);
            assertThat(result.items()).containsExactly(body);
            assertThat(result.next()).isEmpty();
            assertThat(parts.find(byCollection).items()).isEmpty();
            assertThat(parts.find(new ItemParts.Find(kind, "", new ItemParts.Page(0, 10)))
                            .items())
                    .containsExactly(body);
            var document = (ItemParts.Content) parts.open(body);
            assertThat(document.value().fields()).containsEntry("title", TITLE).doesNotContainKey("collection");
            var content = (ItemParts.Content) parts.open(body.part(PartType.TEXT, "text"));
            assertThat(content.value().parts())
                    .extracting(part -> part.content())
                    .containsExactly(BODY);
            assertThat(parts.open(
                            ItemParts.Address.item(kind, text(other.itemId())).at("3")))
                    .isEqualTo(ItemParts.Gap.REFUSED);
        });

        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        read("/documents?collection=" + place.getId(), true).expectStatus().isNotFound();
        read("/documents?size=1", true)
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids).asInstanceOf(LIST).containsExactly(text(shared.itemId())))
                .jsonPath("$.content[0].collectionId")
                .doesNotExist()
                .jsonPath("$.content[0].reference.place")
                .doesNotExist()
                .jsonPath("$.nextCursor")
                .doesNotExist();
        read("/insights", true)
                .expectBody()
                .jsonPath("$.documents.count")
                .isEqualTo(1)
                .jsonPath("$.collections")
                .isEmpty();

        update(
                workspace.getId(),
                "DELETE FROM outline.document_user WHERE workspace_id=? AND document_id=?",
                workspace.getId(),
                caller.call(() -> Objects.requireNonNull(documents.mirrorId(shared))));
        assertThat(caller.call(() -> parts.open(body))).isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(caller.call(() -> parts.find(search)).items()).isEmpty();
        read("/documents/" + shared.itemId(), true).expectStatus().isNotFound();
    }

    @Test
    void shouldKeepADocumentReadableWhenASyncConfirmsAccessDuringTheRead() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        var place = collection(connection);
        var item = publish(connection, place, "export", null, collections.databaseNow(), List.of());
        var caller = OrganizationJobs.workspace(workspace.getId());
        var body = ItemParts.Address.item(DocumentEvents.DOCUMENT.value(), text(item.itemId()))
                .at("3");
        var parts = caller.call(() ->
                itemReaders.bind(workspace.getId(), connection.getId(), accountId(user), ItemReaders.Purpose.VIEW));
        var before = caller.call(() -> parts.visibility(body));
        assertThat(before).isPresent();

        // The reader takes its time before the query. A check that commits in between is newer than that time.
        update(
                workspace.getId(),
                "UPDATE outline.collection SET readers_synced_at=clock_timestamp()+interval '1 minute' WHERE workspace_id=? AND id=?",
                workspace.getId(),
                place.getId());
        update(
                workspace.getId(),
                "UPDATE outline.document_user SET checked_at=clock_timestamp()+interval '1 minute' WHERE workspace_id=?",
                workspace.getId());

        assertThat(caller.call(() -> parts.visibility(body))).isEqualTo(before);
    }

    /** An access event withdraws the readers and reads them again. A Review waits for that, and not for a real end. */
    @Test
    void shouldTellAWithdrawnListOfReadersFromAnEndOfAccess() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        var place = collection(connection);
        var id = text(publish(connection, place, "export", null, collections.databaseNow(), List.of())
                .itemId());
        long owner = workspace.getId();
        var review = new SourceOperations.Access(owner, 0, "review", "review", 1, "OPERATIONAL");
        var caller = OrganizationJobs.workspace(owner);
        var keys = caller.call(() -> operations.capture(review, id, "3")).orElseThrow();
        assertThat(caller.call(() -> operations.confirmsReaders(review, id, "3")))
                .isFalse();

        update(
                owner,
                "UPDATE outline.collection SET proof_generation=proof_generation+1,readers_synced_at=NULL,permission=NULL,"
                        + "memberships_synced_at=NULL,reader_lifecycle=NULL,reader_credential=NULL WHERE workspace_id=? AND id=?",
                owner,
                place.getId());
        assertThat(caller.call(() -> operations.permits(review, id, "3", keys.dependencies())))
                .isFalse();
        assertThat(caller.call(() -> operations.confirmsReaders(review, id, "3")))
                .isTrue();

        update(
                owner,
                "UPDATE outline.collection SET state='PAUSED' WHERE workspace_id=? AND id=?",
                owner,
                place.getId());
        assertThat(caller.call(() -> operations.confirmsReaders(review, id, "3")))
                .isFalse();
    }

    /** A Review asks again before each step. One refusal ends it, so a sync in the middle must not look like one. */
    @Test
    void shouldStillReadTheTextAndCommentsWhenASyncConfirmsTheSameRevisionBetweenTwoQueries() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        link(connection, accountId(peer), "peer");
        var place = collection(connection);
        var now = collections.databaseNow();
        long item = publish(
                        connection,
                        place,
                        "export",
                        null,
                        now,
                        List.of(new Revision("1", now.minusSeconds(1000), "writer")))
                .itemId();
        var caller = OrganizationJobs.workspace(workspace.getId());
        var reading = beans.getBean(OutlineAccess.class);
        var stored = beans.getBean(OutlineWorkRepository.class);
        var access = caller.call(() -> reading.of(workspace.getId(), accountId(user), text(connection.getId())))
                .getFirst();
        var first = caller.call(() -> reading.rows(access, item, 1)).getFirst();
        var comments = caller.call(() -> reading.comments(access, first));
        assertThat(comments).isNotEmpty();

        update(
                workspace.getId(),
                "UPDATE outline.document SET version=version+1 WHERE workspace_id=? AND item_id=?",
                workspace.getId(),
                item);

        assertThat(caller.call(() -> stored.content(workspace.getId(), access.server(), access.reader(), item, first)))
                .hasValueSatisfying(content -> assertThat(content.body()).isEqualTo(BODY));
        assertThat(caller.call(() -> reading.comments(access, first))).isEqualTo(comments);
        assertThat(caller.call(() -> stored.stored(workspace.getId(), connection.getId(), first)))
                .hasValueSatisfying(lists -> assertThat(lists.comments()).isNotNull());

        update(
                workspace.getId(),
                "UPDATE outline.document SET outline_revision=outline_revision+1 WHERE workspace_id=? AND item_id=?",
                workspace.getId(),
                item);
        assertThat(caller.call(() -> stored.content(workspace.getId(), access.server(), access.reader(), item, first)))
                .isEmpty();
    }

    @Test
    void shouldCountTheSameDocumentsThatItListsForEachFilter() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        long peerLink = link(connection, accountId(peer), "peer");
        var place = collection(connection);
        var now = collections.databaseNow();
        var revisions = List.of(
                new Revision("1", now.minusSeconds(1000), "writer"), new Revision("2", now.minusSeconds(500), "peer"));
        long top = publish(connection, place, "export", null, now, revisions).itemId();
        long child =
                publish(connection, place, "child", "export", now, revisions).itemId();
        long still = publish(connection, place, "still", null, now, List.of()).itemId();
        update(
                workspace.getId(),
                "UPDATE outline.document SET outline_updated_at = ? WHERE document_id = 'still'",
                Timestamp.from(now.minusSeconds(172800)));
        String key = text(place.getId());

        read("/documents", true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids).asInstanceOf(LIST).containsExactly(text(child), text(top), text(still)))
                .jsonPath("$.content[0].parentDocumentId")
                .isEqualTo(text(top))
                .jsonPath("$.content[0].collectionId")
                .isEqualTo(key)
                .jsonPath("$.content[0].revisions")
                .isEqualTo(2)
                .jsonPath("$.content[0].lastEditedBy.id")
                .isEqualTo(GitProviderRegistry.linkReferenceId(peerLink))
                .jsonPath("$.content[0].unresolvedComments")
                .isEqualTo(1)
                .jsonPath("$.content[2].lastEditedBy")
                .doesNotExist()
                .jsonPath("$.content[2].unresolvedComments")
                .isEqualTo(0);
        var cursor = new String[1];
        read("/documents?size=1", true).expectBody().jsonPath("$.nextCursor").value(next -> cursor[0] = (String) next);
        read("/documents?size=2&cursor=" + cursor[0], true)
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids).asInstanceOf(LIST).containsExactly(text(top), text(still)))
                .jsonPath("$.nextCursor")
                .doesNotExist();

        same("", 3);
        same("?collection=" + key, 3);
        same("?unresolved=true", 2);
        same("?unresolved=false", 1);
        same("?quietSince=" + day(now.minusSeconds(500)), 1);
        same("?from=" + day(now.minusSeconds(1000)), 2);
        same("?from=" + day(now.minusSeconds(172800)) + "&to=" + day(now.minusSeconds(86400)), 3);
        same("?person=member." + accountId(peer), 2);
        same("?person=me&person=member." + accountId(peer), 3);
        same("?q=STALLED", 3);
        same("?q=a%20%26%20b", 0);
        same("?q=nothing", 0);
        read("/insights?unresolved=false", true)
                .expectBody()
                .jsonPath("$.unresolved")
                .doesNotExist();
        read("/insights?from=" + day(now.minusSeconds(172800)), true)
                .expectBody()
                .jsonPath("$.collections[0].collectionId")
                .isEqualTo(key)
                .jsonPath("$.collections[0].unresolved.count")
                .isEqualTo(2)
                .jsonPath("$.days[0].documents.count")
                .isEqualTo(3);

        for (var refused : List.of("?collection=0", "?collection=" + key + "&collection=x", "?person=member.0"))
            for (var path : List.of("/documents", "/insights"))
                read(path + refused, true).expectStatus().isNotFound();
        for (var malformed : List.of("?size=0", "?size=51", "?cursor=x", "?from=2026-01-02&to=2026-01-02", "?from=now"))
            read("/documents" + malformed, true).expectStatus().isBadRequest();
        for (var malformed : List.of(
                "?collection=",
                "?place=" + key,
                "?person=",
                "?q=",
                "?persn=me",
                "?q=a&q=b",
                "?from=-999999999-01-01&to=2026-01-01"))
            for (var path : List.of("/documents", "/insights"))
                read(path + malformed, true).expectStatus().isBadRequest();
        read("/documents", false).expectBody().jsonPath("$.content").isEmpty();
        read("/insights", false).expectBody().jsonPath("$.documents.count").isEqualTo(0);
        read("/documents?collection=" + key, false).expectStatus().isNotFound();

        // An admin hides the reader. That takes nothing from the reader, and others no longer find them.
        String own = "?person=member." + accountId(user);
        read("/documents" + own, false).expectStatus().isOk();
        fixtureRows.update(
                "UPDATE membership SET hidden = true WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                accountId(user));
        // The hidden reader wrote this one too, but only the other member may open it.
        publish(connection, collection(connection, "handbook", "peer"), "shared", null, now, revisions);
        String others = "person=member." + accountId(peer);
        same("?person=me", 3);
        same(own, 3);
        same("?" + others, 2);
        same("?person=me&" + others, 3);
        for (var filter : List.of("", "?person=me", "?" + others))
            read("/insights" + filter, false)
                    .expectBody()
                    .jsonPath("$.documents.count")
                    .isEqualTo(1);
        for (var filter : List.of(own, own + "&person=me", "?" + others + "&person=member." + accountId(user)))
            for (var path : List.of("/documents", "/insights"))
                read(path + filter, false).expectStatus().isNotFound();

        // Without the collection, the reader does not find their own documents in it either.
        update(
                workspace.getId(),
                "UPDATE outline.collection SET state='DELETED',permission=NULL,readers_synced_at=NULL,"
                        + "reader_lifecycle=NULL,reader_credential=NULL,memberships_synced_at=NULL WHERE workspace_id=? AND id=?",
                workspace.getId(),
                place.getId());
        same("?person=me", 0);
        same(own, 0);
        same("?person=me&" + others, 0);
    }

    @Test
    void shouldListACollectionUnderItsCurrentNameUntilTheReaderCanOpenNothingInIt() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        link(connection, accountId(peer), "peer");
        var other = createWorkspace("outline-other", "Other", "outline-other", AccountType.ORG, peer);
        ensureMembership(other, user, Membership.WorkspaceRole.MEMBER);
        var collection = collection(connection);
        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        publish(connection, collection, "export", null, collections.databaseNow(), List.of());

        read("/collections", true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].id")
                .isEqualTo(text(collection.getId()))
                .jsonPath("$[0].name")
                .isEqualTo("Runbooks")
                .jsonPath("$[0].state")
                .isEqualTo("ACTIVE")
                .jsonPath("$[0].updatedAt")
                .doesNotExist()
                .jsonPath("$[0].complete")
                .isEqualTo(false);
        read("/collections", false)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .isEmpty();
        request("/workspaces/outline-other/work/outline/collections", true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .isEmpty();

        var read = Timestamp.from(collections.databaseNow());
        update(
                workspace.getId(),
                "UPDATE outline.collection SET name='Handbook',archived_at=?,documents_synced_at=?,sync_status='COMPLETE'"
                        + " WHERE workspace_id=? AND id=?",
                read,
                read,
                workspace.getId(),
                collection.getId());
        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        update(
                workspace.getId(),
                "UPDATE outline.collection SET archived_at=NULL WHERE workspace_id=? AND id=?",
                workspace.getId(),
                collection.getId());
        read("/collections", true)
                .expectBody()
                .jsonPath("$[0].id")
                .isEqualTo(text(collection.getId()))
                .jsonPath("$[0].name")
                .isEqualTo("Handbook")
                .jsonPath("$[0].state")
                .isEqualTo("ACTIVE")
                .jsonPath("$[0].updatedAt")
                .exists()
                .jsonPath("$[0].complete")
                .isEqualTo(true);

        // The only document is withheld for one of its writers, and nothing tells the reader that it is there.
        editedBy(workspace, "peer");
        read("/collections", true).expectBody().jsonPath("$.length()").isEqualTo(1);
        var editor = accountRepository.findById(accountId(peer)).orElseThrow();
        editor.setAiChoice(AiChoice.NO_AI);
        long me = accountId(user);
        // The choice changes in the middle of a read. What the read still asks is of the moment that admitted the
        // document.
        var same = OrganizationJobs.workspace(workspace.getId())
                .call(() -> shelves.read(workspace.getId(), me, shelf -> {
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> accountRepository.saveAndFlush(editor)))
                            .join();
                    return references.references(
                            workspace.getId(),
                            me,
                            shelf.documents().stream()
                                    .map(OutlineShelves.Shelved::item)
                                    .toList());
                }));
        assertThat(same).hasValueSatisfying(shown -> assertThat(shown).hasSize(1));
        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        read("/documents?collection=" + collection.getId(), true).expectStatus().isNotFound();
        editedBy(workspace, "writer");
        read("/collections", true).expectBody().jsonPath("$.length()").isEqualTo(1);

        // A deleted collection loses the proof of its readers with its state.
        update(
                workspace.getId(),
                "UPDATE outline.collection SET state='DELETED',permission=NULL,readers_synced_at=NULL,"
                        + "reader_lifecycle=NULL,reader_credential=NULL,memberships_synced_at=NULL WHERE workspace_id=? AND id=?",
                workspace.getId(),
                collection.getId());
        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        read("/documents?collection=" + collection.getId(), true).expectStatus().isNotFound();
        update(
                workspace.getId(),
                "UPDATE outline.collection SET state='ENABLED', permission='read',readers_synced_at=now(),"
                        + "reader_lifecycle=?,reader_credential=? WHERE workspace_id=? AND id=?",
                Objects.requireNonNull(collection.getReaderLifecycle()),
                Objects.requireNonNull(collection.getReaderCredential()),
                workspace.getId(),
                collection.getId());
        read("/collections", true).expectBody().jsonPath("$.length()").isEqualTo(1);
        var current = connections.findById(connection.getId()).orElseThrow();
        current.setCredentials(null, credentials);
        connections.saveAndFlush(current);
        read("/collections", true).expectBody().jsonPath("$").isEmpty();
    }

    @Test
    void shouldListAndCountNothingAfterTheConnectionEnded() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var connection = OutlineTestFixtures.connection(connections, workspace);
        link(connection, accountId(user), "writer");
        var collection = collection(connection);
        long document = publish(connection, collection, "export", null, collections.databaseNow(), List.of())
                .itemId();
        read("/collections", true).expectBody().jsonPath("$.length()").isEqualTo(1);
        same("", 1);

        var ended = connections.findById(connection.getId()).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        read("/collections", true).expectBody().jsonPath("$").isEmpty();
        same("", 0);
        read("/documents/" + document, true).expectStatus().isNotFound();
        read("/documents?collection=" + collection.getId(), true).expectStatus().isNotFound();
    }

    private void editedBy(Workspace workspace, String subject) {
        update(
                workspace.getId(),
                "UPDATE outline.document SET updated_by_subject=?,version=version+1 WHERE workspace_id=?",
                subject,
                workspace.getId());
    }

    private void same(String filter, int documents) {
        read("/documents" + filter, true)
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(documents);
        read("/insights" + filter, true)
                .expectBody()
                .jsonPath("$.documents.count")
                .isEqualTo(documents)
                .jsonPath("$..[?(@.query)]")
                .value(numbers -> assertThat(numbers).asInstanceOf(LIST).allSatisfy(this::listsWhatItCounts));
    }

    private void listsWhatItCounts(Object number) {
        var count = (Map<?, ?>) number;
        read("/documents?" + count.get("query"), true)
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(count.get("count"));
    }

    private static LocalDate day(Instant time) {
        return LocalDate.ofInstant(time, ZoneOffset.UTC);
    }

    private static String text(long id) {
        return Long.toString(id);
    }

    /** Both servers use the same numbers for a person, a collection and a document. */
    @Test
    void shouldShowEachReaderOnlyWhatTheyMayOpenInEachOfTwoConnections() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
        var peer = persistUser("mentor");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long space = workspace.getId();
        long mine = accountId(user);
        long theirs = accountId(peer);
        var wiki = OutlineTestFixtures.connection(connections, workspace, "https://wiki.example.com");
        var docs = OutlineTestFixtures.connection(connections, workspace, "https://docs.example.com");
        link(wiki, mine, "writer");
        link(docs, theirs, "writer");
        link(docs, mine, "lead");
        var now = collections.databaseNow();
        var inWiki = publish(wiki, collection(wiki), "export", null, now, List.of());
        var inDocs = publish(docs, collection(docs), "export", null, now, List.of());
        var forLead = publish(docs, collection(docs, "handbook", "lead"), "handover", null, now, List.of());

        OrganizationJobs.workspace(space).run(() -> {
            var range = new TimeRange(now.minusSeconds(200000), now);
            var everything = new Query(space, mine, range, false, null, null, 20);
            assertThat(reader.activity(everything))
                    .extracting(entry -> entry.item())
                    .containsExactlyInAnyOrder(inWiki, forLead);
            assertThat(reader.activity(new Query(space, mine, range, false, null, null, 1)))
                    .singleElement()
                    .isEqualTo(reader.activity(everything).getFirst());
            assertThat(reader.activity(new Query(space, theirs, range, false, null, null, 20)))
                    .extracting(entry -> entry.item())
                    .containsExactly(inDocs);
            var happened = reader.activity(space, mine, range.from(), range.to());
            assertThat(happened.incomplete()).isEmpty();
            assertThat(happened.events()).extracting(event -> event.item()).containsOnly(inWiki, forLead);
            var proven = reader.activity(space, theirs, range.from(), range.to());
            assertThat(proven.events()).extracting(event -> event.item()).containsOnly(inDocs);
            // This person has no account in the wiki, so the answer names it as a gap.
            assertThat(proven.incomplete())
                    .extracting(origin -> origin.sourceKey())
                    .containsExactly(wiki.getId().toString());
            assertThat(reader.places(space, mine))
                    .filteredOn(place -> "COLLECTION".equals(place.kind()))
                    .extracting(place -> place.reference().origin().sourceKey())
                    .containsExactlyInAnyOrder(
                            wiki.getId().toString(), docs.getId().toString());
            assertThat(reader.forMember(space, mine)).hasSize(2);
            assertThat(reader.forMember(space, theirs)).hasSize(1);
        });

        // The addresses of the documents answer the same way.
        read("/documents", true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(LIST)
                        .containsExactlyInAnyOrder(text(inWiki.itemId()), text(forLead.itemId())));
        read("/documents", false)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids).asInstanceOf(LIST).containsExactly(text(inDocs.itemId())));
        read("/documents/" + inWiki.itemId(), true).expectStatus().isOk();
        read("/documents/" + inDocs.itemId(), true).expectStatus().isNotFound();
        read("/documents/" + inDocs.itemId(), false).expectStatus().isOk();
        read("/documents/" + inWiki.itemId(), false).expectStatus().isNotFound();
    }

    private ProviderReference.Visible visible(ItemRef item, long account) {
        return (ProviderReference.Visible) Objects.requireNonNull(references
                .references(item.workspaceId(), account, List.of(item))
                .get(item.itemId()));
    }

    private String listedDocument(Connection connection) {
        return Long.toString(
                publish(connection, collection(connection), "export", null, collections.databaseNow(), List.of())
                        .itemId());
    }

    private OutlineCollection collection(Connection connection) {
        return collection(connection, "runbooks", "writer");
    }

    private final Map<Long, String> collectionReaders = new HashMap<>();

    private OutlineCollection collection(Connection connection, String nativeId, String reader) {
        long workspace = connection.getWorkspaceId();
        var place = new OutlineCollection();
        place.setWorkspaceId(workspace);
        place.setConnectionId(connection.getId());
        place.setCollectionId(nativeId);
        place.setName("Runbooks");
        databaseTestUtils.saveInWorkspace(workspace, collections, place);
        var now = collections.databaseNow();
        place.recordAccess(place.selection(), now.minusSeconds(30), "read");
        var listing = place.selection();
        assertThat(place.confirmAccess(
                        listing, connection.getLifecycleGeneration(), connection.getCredentialsGeneration()))
                .isTrue();
        databaseTestUtils.saveInWorkspace(workspace, collections, place);
        collectionReaders.put(place.getId(), reader);
        return place;
    }

    private ItemRef publish(
            Connection connection,
            OutlineCollection place,
            String nativeId,
            @Nullable String parent,
            Instant now,
            List<Revision> revisions) {
        long workspace = connection.getWorkspaceId();
        var listing = place.selection();
        var doc = new OutlineDocument();
        doc.setWorkspaceId(workspace);
        doc.setConnectionId(connection.getId());
        doc.setCollectionId(place.getCollectionId());
        doc.setDocumentId(nativeId);
        doc.setItemId(WorkFixtures.supply(
                        doc.getWorkspaceId(), doc.getConnectionId(), DocumentEvents.DOCUMENT, doc.getDocumentId(), null)
                .itemId());
        doc.setParentDocumentId(parent);
        doc.setCreatedByName("Writer");
        doc.setSlug("recover-a-stalled-" + nativeId + "-x7HWxYz9");
        doc.setTitle(TITLE);
        doc.setCreatedBySubject("writer");
        doc.setBodyMarkdown(BODY);
        doc.setContentHash(CanonicalDigest.sha256Hex(BODY));
        doc.setOutlineRevision(3L);
        doc.setPublishedAt(now.minusSeconds(172800));
        doc.setOutlineUpdatedAt(now.minusSeconds(3600));
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            documents.saveAndFlush(doc);
            assertThat(documents.confirmListed(
                            workspace, connection.getId(), listing, new Long[] {doc.getId()}, new Long[] {
                                doc.getVersion()
                            }))
                    .containsExactly(doc.getId());
            OutlineTestFixtures.allow(
                    jdbc, connection, doc, Objects.requireNonNull(collectionReaders.get(place.getId())));
        });
        if (!revisions.isEmpty()) {
            OrganizationJobs.workspace(workspace).run(() -> {
                var grant = sources.access(workspace, connection.getId()).orElseThrow();
                transactions.executeWithoutResult(status -> activity.replace(
                        grant,
                        listing,
                        OutlineDocumentSnapshot.of(doc),
                        doc.getVersion() + 1,
                        Optional.of(List.of(
                                new Comment(
                                        "root",
                                        null,
                                        "peer",
                                        now.minusSeconds(700),
                                        now.minusSeconds(700),
                                        "Opening",
                                        null,
                                        null,
                                        null),
                                new Comment(
                                        "reply",
                                        "root",
                                        "writer",
                                        now.minusSeconds(600),
                                        now.minusSeconds(600),
                                        "Reply",
                                        null,
                                        null,
                                        null))),
                        Optional.of(revisions)));
            });
        }
        return new ItemRef(
                workspace, Objects.requireNonNull(doc.getItemId()), DocumentEvents.DOCUMENT, connection.getId());
    }
}
