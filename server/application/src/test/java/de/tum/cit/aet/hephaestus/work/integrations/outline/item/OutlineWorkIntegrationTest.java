package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.WorkRelations.Root;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentProjection;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentProjection.ProjectedDocument;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineActivityService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Position;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Query;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Team;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
    private ConnectionRepository connections;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SourceOperations operations;

    @Test
    void shouldShowTheDocumentAndCaptureItsTextOnlyForTheListedReader() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("outline-work", "Outline work", "outline-work", AccountType.ORG, user);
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
        var snapshot = operations.capture(reader, id, null).orElseThrow();
        assertThat(snapshot.sections()).singleElement().satisfies(section -> {
            assertThat(section.scope()).isEqualTo("document");
            assertThat(section.status()).isEqualTo("complete");
            assertThat(section.entries()).singleElement().satisfies(entry -> {
                assertThat(entry.revision()).isEqualTo(snapshot.revision());
                assertThat(entry.path()).isEqualTo("item/document.md");
                assertThat(entry.text()).isEqualTo(BODY);
            });
        });
        assertThat(operations.permits(reader, id, snapshot.revision(), snapshot.dependencies()))
                .isTrue();
        assertThat(operations.capture(other, id, null)).isEmpty();
        assertThat(operations.permits(other, id, snapshot.revision(), snapshot.dependencies()))
                .isFalse();
    }

    private WebTestClient.ResponseSpec get(String path, boolean listed) {
        var request = http.get().uri(ITEMS + path);
        if (listed) request.headers(TestAuthUtils.withCurrentUser());
        else request.headers(headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user"));
        return request.exchange();
    }

    private void link(Connection connection, long accountId, String subject) {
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
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(Objects.requireNonNull(connection.getProviderAccountId()));
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }

    @Autowired
    private OutlineWorkReader reader;

    @Autowired
    private OutlineReferences references;

    @Autowired
    private OutlineRelations relations;

    @Autowired
    private Outline sources;

    @Autowired
    private OutlineActivityService activity;

    @Autowired
    private DocumentProjection projection;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private JdbcTemplate jdbc;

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
        link(connection, mine, "writer");
        link(connection, theirs, "peer");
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
            assertThat(Objects.requireNonNull(entry.author()).id()).isEqualTo("writer");
            assertThat(entry.counts()).containsExactlyInAnyOrderEntriesOf(Map.of("PUBLISHED", 1, "REVISED", 2));
            assertThat(entry.occurrences())
                    .extracting(SourceOccurrenceDTO::occurredAt)
                    .containsExactly(now.minusSeconds(500), now.minusSeconds(1000), range.from());
            assertThat(Objects.requireNonNull(entry.occurrences().getFirst().actor())
                            .id())
                    .isEqualTo("peer");
            assertThat(entry.occurrences().getLast().actor()).isNull();
        });
        var peers = new Team(Set.of(theirs), Set.of(), Set.of());
        var peerEdits = reader.activity(new Query(space, mine, range, false, source, null, 1, false, peers))
                .getFirst();
        assertThat(peerEdits.counts()).containsExactlyEntriesOf(Map.of("REVISED", 1));
        assertThat(Objects.requireNonNull(
                                Objects.requireNonNull(peerEdits.facts()).lastEditor())
                        .id())
                .isEqualTo("peer");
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
        jdbc.update(
                "UPDATE outline_collection SET readers_synced_at=readers_synced_at-interval '9 hours' WHERE id=?",
                place.getId());
        var stale = reader.activity(space, mine, range.from(), range.to());
        assertThat(stale.events()).isEmpty();
        assertThat(stale.incomplete()).hasSize(1);
        jdbc.update(
                "UPDATE outline_collection SET readers_synced_at=readers_synced_at+interval '9 hours' WHERE id=?",
                place.getId());
        assertThat(reader.forMember(space, theirs)).isEmpty();
        var visible = visible(item, mine);
        assertThat(reader.forMember(space, mine)).containsExactly(visible.origin());
        var detail = reader.detail(item, mine, visible, "3").orElseThrow();
        assertThat(detail.history()).isEqualTo(one.value().getFirst().occurrences());
        var document = Objects.requireNonNull(detail.outline());
        assertThat(document.text()).isEqualTo(BODY);
        assertThat(document.revisions()).extracting(row -> row.id()).containsExactly(to.toString(), from.toString());
        assertThat(document.comments()).extracting(row -> row.body()).containsExactly("Opening", "Reply");
        assertThat(reader.comparison(space, mine, item.itemId(), from, to)).isPresent();
        assertThat(reader.comparison(space, mine, item.itemId(), from, UUID.randomUUID()))
                .isEmpty();
        assertThat(reader.comparison(space, theirs, item.itemId(), from, to)).isEmpty();
        assertThat(document.publishedAt()).isEqualTo(range.from());
        assertThat(document.author()).isEqualTo(own.author());
        assertThat(reader.detail(item, mine, visible, "2")).isEmpty();
        assertThat(reader.detail(item, theirs, visible, "3")).isEmpty();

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
        var restricted = reader.detail(item, mine, visible, "3").orElseThrow();
        assertThat(Objects.requireNonNull(restricted.outline()).comments()).isEmpty();
        jdbc.update("""
            UPDATE outline_document SET outline_revisions=outline_revisions #- ARRAY['entries',?,'createdAt'],version=version+1
            WHERE workspace_id=? AND id=?
            """, from.toString(), space, item.sourceId());
        assertThat(reader.detail(item, mine, visible, "3").orElseThrow().history())
                .extracting(SourceOccurrenceDTO::kind)
                .containsExactly("PUBLISHED");
        jdbc.update(
                "UPDATE outline_document SET outline_revision=4,version=version+1 WHERE workspace_id=? AND id=?",
                space,
                child.sourceId());
        assertThat(reader.activity(all))
                .hasSize(2)
                .allSatisfy(entry -> assertThat(entry.counts()).containsExactlyEntriesOf(Map.of("PUBLISHED", 1)));
        connection.setCredentials(null, credentials);
        connections.saveAndFlush(connection);
        assertThat(reader.activity(all)).isEmpty();
        assertThat(reader.forMember(space, mine)).isEmpty();
        assertThat(reader.detail(item, mine, visible, "3")).isEmpty();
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
                .containsExactlyInAnyOrder(wiki.getId().toString(), docs.getId().toString());
        assertThat(reader.forMember(space, mine)).hasSize(2);
        assertThat(reader.forMember(space, theirs)).hasSize(1);

        assertThat(projection.searchDocuments(space, mine, "export", 10))
                .extracting(ProjectedDocument::mirrorId)
                .containsExactlyInAnyOrder(inWiki.sourceId(), forLead.sourceId());
        assertThat(projection.searchDocuments(space, theirs, "export", 10))
                .extracting(ProjectedDocument::mirrorId)
                .containsExactly(inDocs.sourceId());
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

    private OutlineCollection collection(Connection connection, String nativeId, String reader) {
        long workspace = connection.getWorkspaceId();
        var place = new OutlineCollection();
        place.setWorkspaceId(workspace);
        place.setConnectionId(connection.getId());
        place.setCollectionId(nativeId);
        place.setName("Runbooks");
        collections.saveAndFlush(place);
        var now = collections.databaseNow();
        place.recordTeamAccess(place.selection(), now.minusSeconds(30), "read");
        var listing = place.selection();
        assertThat(place.confirmReader(
                        listing, reader, connection.getLifecycleGeneration(), connection.getCredentialsGeneration()))
                .isTrue();
        collections.saveAndFlush(place);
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
        documents.saveAndFlush(doc);
        transactions.executeWithoutResult(status -> assertThat(documents.confirmListed(
                        workspace, connection.getId(), listing, new Long[] {doc.getId()}, new Long[] {doc.getVersion()
                        }))
                .containsExactly(doc.getId()));
        if (!revisions.isEmpty()) {
            var grant = sources.access(workspace, connection.getId()).orElseThrow();
            transactions.executeWithoutResult(status -> activity.replace(
                    grant,
                    listing,
                    OutlineDocumentSnapshot.of(doc),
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
        }
        return index.importRoot(
                new ItemRegistration(workspace, DocumentEvents.DOCUMENT, doc.getId(), null, null), connection.getId());
    }
}
