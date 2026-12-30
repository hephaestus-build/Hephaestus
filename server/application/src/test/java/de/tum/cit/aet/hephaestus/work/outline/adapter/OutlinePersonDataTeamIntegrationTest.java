package de.tum.cit.aet.hephaestus.work.outline.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineActivityStore;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class OutlinePersonDataTeamIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IntegrationOutlinePersonDataCatalog catalog;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private EntityManager entities;

    @Autowired
    private OutlineActivityStore activity;

    @ParameterizedTest
    @ValueSource(strings = {"outline_comment", "outline_comment_resolver", "outline_revision"})
    void shouldRedactOnePersonsActivityAndRejectAnEarlierRefresh(String storeName) {
        String team = UUID.randomUUID().toString();
        String otherTeam = UUID.randomUUID().toString();
        var doc = document(team);
        var other = document(otherTeam);
        var now = Instant.parse("2026-12-29T04:00:00Z");
        var selection = new Selection(7, "collection", 5);
        var person = "same-native-subject";
        var comments = List.of(
                new Comment("c", null, person, now, now, "private comment", "source", now, "peer"),
                new Comment("d", null, "peer", now, now, "other words", null, now, person));
        var revisions = List.of(new Revision("r", now, person));
        for (var entry : java.util.Map.of(team, doc, otherTeam, other).entrySet()) {
            var row = entry.getValue();
            row.setPublishedAt(now);
            row.setOutlineRevision(3L);
            documents.saveAndFlush(row);
            activity.replace(
                    grant(row, entry.getKey()),
                    selection,
                    listed(row, selection),
                    Optional.of(comments),
                    Optional.of(revisions));
            assertThat(activity.activity(row.getWorkspaceId(), row.getConnectionId(), List.of(row.getId())))
                    .hasSize(3);
        }
        entities.clear();
        var before = listed(documents.findById(doc.getId()).orElseThrow(), selection);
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
        var keys = store.select(scope);
        assertThat(keys.rows()).hasSize(1);
        var exported = PersonDataBundles.records(store, keys, scope);
        assertThat(exported).hasSize(1);
        assertThat(exported.toString()).doesNotContain("other words");
        if (!storeName.equals("outline_comment"))
            assertThat(exported.toString()).doesNotContain("private comment");
        assertThat(store.erase(keys, scope)).isEqualTo(1);
        activity.replace(grant(doc, team), selection, before, Optional.of(comments), Optional.of(revisions));
        assertThat(store.select(scope).rows()).isEmpty();
        assertThat(store.erase(keys, scope)).isZero();
        assertThat(activity.activity(doc.getWorkspaceId(), doc.getConnectionId(), List.of(doc.getId())))
                .hasSize(2);
        assertThat(activity.activity(other.getWorkspaceId(), other.getConnectionId(), List.of(other.getId())))
                .hasSize(3);
    }

    private OutlineDocumentSnapshot listed(OutlineDocument doc, Selection selection) {
        var before = OutlineDocumentSnapshot.of(doc);
        assertThat(documents.confirmListed(
                        doc.getWorkspaceId(),
                        doc.getConnectionId(),
                        doc.getCollectionId(),
                        selection.registrationId(),
                        selection.generation(),
                        new Long[] {doc.getId()},
                        new Long[] {doc.getVersion()}))
                .containsExactly(doc.getId());
        return before;
    }

    private static Outline.Access grant(OutlineDocument doc, String team) {
        var source = new de.tum.cit.aet.hephaestus.connections.contract.Connection(
                doc.getWorkspaceId(), doc.getConnectionId(), "outline", team);
        return new Outline.Access(
                new de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant(source, 1, 1),
                team,
                "https://wiki.example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"outline_document", "outline_document_editor", "outline_document_collaborator"})
    void exportAndErasureCannotAliasAnotherTeamsNativeSubject(String storeName) {
        String firstTeam = UUID.randomUUID().toString();
        String secondTeam = UUID.randomUUID().toString();
        var first = document(firstTeam);
        var second = document(secondTeam);
        long firstId = first.getId();
        long secondId = second.getId();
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
        var selected = store.select(person);
        assertThat(selected.rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns().get("id")).isEqualTo(Long.toString(firstId)));
        assertThat(PersonDataBundles.records(store, selected, person)).hasSize(1);
        assertThat(store.erase(selected, person)).isEqualTo(1L);
        entities.clear();
        var untouched = documents.findById(secondId).orElseThrow();
        assertThat(untouched.getCreatedBySubject()).isEqualTo("same-native-subject");
        assertThat(untouched.getUpdatedBySubject()).isEqualTo("same-native-subject");
        assertThat(untouched.getCollaboratorSubjects()).containsExactly("same-native-subject");
        assertThat(untouched.getBodyMarkdown()).isEqualTo("Other team retains its source");
        var erased = documents.findById(firstId).orElseThrow();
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
                assertThat(erased.getCollaboratorSubjects()).isNullOrEmpty();
            default -> throw new IllegalArgumentException(storeName);
        }
    }

    private OutlineDocument document(String team) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("outline-team-" + UUID.randomUUID()));
        var connection = new Connection(
                workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://wiki.example.com", team));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        var doc = new OutlineDocument();
        doc.setWorkspaceId(workspace.getId());
        doc.setConnectionId(connection.getId());
        doc.setDocumentId("document");
        doc.setCollectionId("collection");
        doc.setTitle("Shared native subject");
        doc.setCreatedBySubject("same-native-subject");
        doc.setUpdatedBySubject("same-native-subject");
        doc.setCollaboratorSubjects(List.of("same-native-subject"));
        doc.setBodyMarkdown("Other team retains its source");
        return documents.saveAndFlush(doc);
    }
}
