package de.tum.cit.aet.hephaestus.work.outline.item;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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

        get("", true)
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
        get("", false).expectStatus().isOk().expectBody().jsonPath("$.content").isEmpty();
        get("/" + id, false)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This work is unavailable.");

        var reader = new SourceOperations.Access(workspace.getId(), accountId(user), "mentor", "turn", 1, "PERSONAL");
        var other = new SourceOperations.Access(workspace.getId(), accountId(peer), "mentor", "turn", 1, "PERSONAL");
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
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.OUTLINE, "https://wiki.example.com")));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(Objects.requireNonNull(connection.getProviderAccountId()));
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }

    private String listedDocument(Connection connection) {
        long workspace = connection.getWorkspaceId();
        var place = new OutlineCollection();
        place.setWorkspaceId(workspace);
        place.setConnectionId(connection.getId());
        place.setCollectionId("runbooks");
        place.setName("Runbooks");
        collections.saveAndFlush(place);
        var now = collections.databaseNow();
        place.recordTeamAccess(place.selection(), now.minusSeconds(30), "read");
        var listing = place.selection();
        assertThat(place.confirmReader(
                        listing, "writer", connection.getLifecycleGeneration(), connection.getCredentialsGeneration()))
                .isTrue();
        collections.saveAndFlush(place);
        var doc = new OutlineDocument();
        doc.setWorkspaceId(workspace);
        doc.setConnectionId(connection.getId());
        doc.setCollectionId(place.getCollectionId());
        doc.setDocumentId("export");
        doc.setSlug("recover-a-stalled-export-x7HWxYz9");
        doc.setTitle(TITLE);
        doc.setCreatedBySubject("writer");
        doc.setBodyMarkdown(BODY);
        doc.setContentHash(CanonicalDigest.sha256Hex(BODY));
        doc.setOutlineRevision(3L);
        doc.setPublishedAt(now.minusSeconds(172800));
        doc.setOutlineUpdatedAt(now.minusSeconds(3600));
        documents.saveAndFlush(doc);
        transactions.executeWithoutResult(status -> assertThat(documents.confirmListed(
                        workspace,
                        connection.getId(),
                        doc.getCollectionId(),
                        place.getId(),
                        listing.generation(),
                        new Long[] {doc.getId()},
                        new Long[] {doc.getVersion()}))
                .containsExactly(doc.getId()));
        var item = index.importRoot(
                new ItemRegistration(workspace, DocumentEvents.DOCUMENT, doc.getId(), null, null), connection.getId());
        return Long.toString(item.itemId());
    }
}
