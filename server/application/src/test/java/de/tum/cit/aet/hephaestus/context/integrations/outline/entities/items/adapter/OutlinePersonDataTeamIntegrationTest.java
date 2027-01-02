package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class OutlinePersonDataTeamIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private OutlineData catalog;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private OutlineActivityRepository activity;

    @Autowired
    private OutlineDocumentErasure erasure;

    @Test
    void deletingACollectionRemovesActivityWithTheDocumentBody() {
        var team = UUID.randomUUID().toString();
        var source = connection(team);
        var doc = document(source);
        var now = Instant.parse("2026-12-29T04:00:00Z");
        var selection = new Selection(7, "collection", 5);
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(source.getWorkspaceId());
            doc.setPublishedAt(now);
            doc.setOutlineRevision(3L);
            var row = documents.saveAndFlush(doc);
            activity.replace(
                    grant(source),
                    selection,
                    listed(row, selection),
                    row.getVersion() + 1,
                    Optional.of(List.of(new Comment("c", null, "peer", now, now, "words", null, null, null))),
                    Optional.of(List.of(new Revision("r", now, "peer"))));
            var ids = List.of(row.getId());
            assertThat(activity.activity(row.getWorkspaceId(), row.getConnectionId(), ids))
                    .hasSize(2);
            erasure.collectionDeletedInOutline(row.getWorkspaceId(), row.getConnectionId(), row.getCollectionId());
            assertThat(activity.activity(row.getWorkspaceId(), row.getConnectionId(), ids))
                    .isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"outline_comment", "outline_comment_resolver", "outline_revision"})
    void shouldRedactOnePersonsActivityAndRejectAnEarlierRefresh(String storeName) {
        String team = UUID.randomUUID().toString();
        String otherTeam = UUID.randomUUID().toString();
        var source = connection(team);
        var doc = document(source);
        var otherSource = connection(otherTeam);
        var other = document(otherSource);
        var now = Instant.parse("2026-12-29T04:00:00Z");
        var selection = new Selection(7, "collection", 5);
        var person = "same-native-subject";
        var comments = List.of(
                new Comment("c", null, person, now, now, "private comment", "source", now, "peer"),
                new Comment("d", null, "peer", now, now, "other words", null, now, person));
        var revisions = List.of(new Revision("r", now, person));
        for (var entry : Map.of(source, doc, otherSource, other).entrySet()) {
            transactions.executeWithoutResult(status -> {
                var original = entry.getValue();
                owners.ofWorkspaceJob(entry.getKey().getWorkspaceId());
                original.setPublishedAt(now);
                original.setOutlineRevision(3L);
                var row = documents.saveAndFlush(original);
                activity.replace(
                        grant(entry.getKey()),
                        selection,
                        listed(row, selection),
                        row.getVersion() + 1,
                        Optional.of(comments),
                        Optional.of(revisions));
                assertThat(activity.activity(row.getWorkspaceId(), row.getConnectionId(), List.of(row.getId())))
                        .hasSize(3);
            });
        }
        var before = OrganizationJobs.workspace(doc.getWorkspaceId())
                .call(() -> Objects.requireNonNull(transactions.execute(status -> listed(
                        documents
                                .findByWorkspaceIdAndId(doc.getWorkspaceId(), doc.getId())
                                .orElseThrow(),
                        selection))));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.OUTLINE, "https://wiki.example.com")));
        var scope = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), person, team)), List.of());
        var store = catalog.contributors().stream()
                .filter(part -> part.store().equals(storeName))
                .findFirst()
                .orElseThrow();
        var keys = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            var frozen = store.select(scope);
            assertThat(frozen.rows()).hasSize(1);
            var exported = PersonDataBundles.records(store, frozen, scope);
            assertThat(exported).hasSize(1);
            assertThat(exported.toString()).doesNotContain("other words");
            if (!storeName.equals("outline_comment"))
                assertThat(exported.toString()).doesNotContain("private comment");
            assertThat(store.erase(frozen, scope)).isEqualTo(1);
            return frozen;
        }));
        OrganizationJobs.workspace(doc.getWorkspaceId())
                .run(() -> transactions.executeWithoutResult(status -> activity.replace(
                        grant(source),
                        selection,
                        before,
                        Objects.requireNonNull(before.version()) + 1,
                        Optional.of(comments),
                        Optional.of(revisions))));
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(scope.accountId(), scope.identities());
            assertThat(store.select(scope).rows()).isEmpty();
            assertThat(store.erase(keys, scope)).isZero();
        });
        assertThat(activityOf(doc)).hasSize(2);
        assertThat(activityOf(other)).hasSize(3);
    }

    private List<OutlineActivityRepository.Activity> activityOf(OutlineDocument doc) {
        return OrganizationJobs.workspace(doc.getWorkspaceId())
                .call(() -> Objects.requireNonNull(transactions.execute(status ->
                        activity.activity(doc.getWorkspaceId(), doc.getConnectionId(), List.of(doc.getId())))));
    }

    private OutlineDocument stored(OutlineDocument doc) {
        return OrganizationJobs.workspace(doc.getWorkspaceId())
                .call(() -> documents
                        .findByWorkspaceIdAndId(doc.getWorkspaceId(), doc.getId())
                        .orElseThrow());
    }

    private OutlineDocumentSnapshot listed(OutlineDocument doc, Selection selection) {
        var before = OutlineDocumentSnapshot.of(doc);
        assertThat(documents.confirmListed(
                        doc.getWorkspaceId(), doc.getConnectionId(), selection, new Long[] {doc.getId()}, new Long[] {
                            doc.getVersion()
                        }))
                .containsExactly(doc.getId());
        return before;
    }

    private Outline.Access grant(Connection connection) {
        String team = Objects.requireNonNull(connection.getProviderAccountId());
        var source = new de.tum.cit.aet.hephaestus.context.connections.contract.Connection(
                connection.getWorkspaceId(), connection.getId(), "outline", team);
        var row = connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
        return new Outline.Access(
                new Grant(source, 1, 1), team, "https://wiki.example.com", Objects.requireNonNull(row.getServerId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"outline_document", "outline_document_editor", "outline_document_collaborator"})
    void exportAndErasureCannotAliasAnotherTeamsNativeSubject(String storeName) {
        String firstTeam = UUID.randomUUID().toString();
        String secondTeam = UUID.randomUUID().toString();
        var first = document(connection(firstTeam));
        var second = document(connection(secondTeam));
        long firstId = first.getId();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseGet(() ->
                        providers.save(new IdentityProvider(IdentityProviderType.OUTLINE, "https://wiki.example.com")));
        var person = new PersonScope(
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "same-native-subject", firstTeam)),
                List.of());
        var store = catalog.contributors().stream()
                .filter(candidate -> candidate.store().equals(storeName))
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> {
            owners.ofPerson(person.accountId(), person.identities());
            var selected = store.select(person);
            assertThat(selected.rows()).singleElement().satisfies(row -> {
                if (storeName.equals("outline_document_collaborator")) {
                    assertThat(row.columns())
                            .containsEntry("workspace_id", String.valueOf(first.getWorkspaceId()))
                            .containsEntry("connection_id", String.valueOf(first.getConnectionId()));
                } else assertThat(row.columns()).containsExactlyEntriesOf(Map.of("id", Long.toString(firstId)));
            });
            assertThat(PersonDataBundles.records(store, selected, person)).hasSize(1);
            assertThat(store.erase(selected, person)).isEqualTo(1L);
        });
        var untouched = stored(second);
        assertThat(untouched.getCreatedBySubject()).isEqualTo("same-native-subject");
        assertThat(untouched.getUpdatedBySubject()).isEqualTo("same-native-subject");
        assertThat(untouched.getCollaboratorSubjects()).containsExactlyInAnyOrder("same-native-subject");
        assertThat(untouched.getBodyMarkdown()).isEqualTo("Other team retains its source");
        var erased = stored(first);
        // The document is the team's: an erasure takes the person's name off it and keeps its words.
        assertThat(erased.getTitle()).isEqualTo("Shared native subject");
        assertThat(erased.getBodyMarkdown()).isEqualTo("Other team retains its source");
        switch (storeName) {
            case "outline_document" -> {
                assertThat(erased.getCreatedBySubject()).isNull();
                assertThat(erased.getCreatedByName()).isNull();
            }
            case "outline_document_editor" ->
                assertThat(erased.getUpdatedBySubject()).isNull();
            case "outline_document_collaborator" ->
                assertThat(erased.getCollaboratorSubjects()).isEmpty();
            default -> throw new IllegalArgumentException(storeName);
        }
    }

    private Connection connection(String team) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("outline-team-" + UUID.randomUUID()));
        var connection = ConnectionFixtures.outline(workspace.getId(), "https://wiki.example.com", team);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private OutlineDocument document(Connection connection) {
        var doc = new OutlineDocument();
        doc.setWorkspaceId(connection.getWorkspaceId());
        doc.setConnectionId(connection.getId());
        doc.setDocumentId("document");
        doc.setItemId(WorkFixtures.supply(
                        doc.getWorkspaceId(), doc.getConnectionId(), DocumentEvents.DOCUMENT, doc.getDocumentId(), null)
                .itemId());
        doc.setCollectionId("collection");
        doc.setTitle("Shared native subject");
        doc.setCreatedBySubject("same-native-subject");
        doc.setUpdatedBySubject("same-native-subject");
        doc.setCollaboratorSubjects(List.of("same-native-subject"));
        doc.setBodyMarkdown("Other team retains its source");
        return databaseTestUtils.saveInWorkspace(connection.getWorkspaceId(), documents, doc);
    }
}
