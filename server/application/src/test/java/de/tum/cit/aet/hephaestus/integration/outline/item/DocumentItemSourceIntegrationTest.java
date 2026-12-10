package de.tum.cit.aet.hephaestus.integration.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.integration.core.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.integration.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.integration.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipReviewSelection;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com"
        })
class DocumentItemSourceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DocumentItemSource resolver;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private MembershipReviewSelection selection;

    @PersistenceContext
    private @Nullable EntityManager entities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldKeepTheTransactionUsableWhenThePinnedSourceChanged() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        document.setContentHash("changed-after-pin");
        documents.saveAndFlush(document);

        var rollbackOnly = new TransactionTemplate(transactions).execute(status -> {
            assertThatThrownBy(() -> resolver.capture(pinned, request())).isInstanceOf(ItemCaptureException.class);
            return status.isRollbackOnly();
        });

        assertThat(rollbackOnly).isFalse();
        Objects.requireNonNull(entities).clear();
        assertThat(documents
                        .findById(Objects.requireNonNull(fixture.item().sourceId()))
                        .orElseThrow()
                        .getContentHash())
                .isEqualTo("changed-after-pin");
    }

    @Test
    void shouldStopAsRemovedWorkWhenOutlineDeletedTheDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        // A tombstone also drops the body and the people it names (ck_outline_document_tombstone).
        document.setDeletedAt(Instant.now());
        document.setBodyMarkdown(null);
        document.setContentHash(null);
        document.setCreatedBySubject(null);
        document.setUpdatedBySubject(null);
        document.setCollaboratorSubjects(null);
        documents.saveAndFlush(document);

        assertThatThrownBy(() -> resolver.pin(fixture.item(), null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
    }

    @Test
    void shouldStopAsNotVisibleWhenTheDocumentOriginIsNotApproved() {
        var fixture = readableDocument("https://unapproved.example.com");

        assertThatThrownBy(() -> resolver.pin(fixture.item(), null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
    }

    @Test
    void aCollaboratorsNoAiChoiceLeavesThePinnedDocumentReadable() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        assertThat(pinned.roles())
                .singleElement()
                .satisfies(role -> assertThat(role.identity().teamId()).isEqualTo(fixture.teamId()));
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.setAiChoice(AiChoice.NO_AI);
        collaborator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(collaborator);

        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        for (var purpose : SourceUsePurpose.values()) {
            assertThat(resolver.permits(fixture.item(), purpose)).isTrue();
            assertThat(resolver.permits(fixture.item(), purpose, human)).isTrue();
        }
        var captured = resolver.capture(pinned, request());
        assertThat(new String(
                        Objects.requireNonNull(captured.files().get(DocumentContentSource.BODY_KEY)),
                        StandardCharsets.UTF_8))
                .isEqualTo("Complete document body");

        long foreignWorkspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("doc-human-" + UUID.randomUUID()))
                .getId();
        assertThat(resolver.permits(
                        new ItemRef(
                                foreignWorkspace,
                                fixture.item().itemId(),
                                DocumentEvents.DOCUMENT,
                                fixture.item().sourceId(),
                                null,
                                null),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                        human))
                .isFalse();
        var unapproved = readableDocument("https://unapproved.example.com");
        assertThat(resolver.permits(unapproved.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
    }

    @Test
    void aCreatorWhoChoseNoAiIsNotReviewedThoughTheDocumentStaysReadable() {
        var fixture = readableDocument("https://wiki.example.com");
        long workspaceId = fixture.item().workspaceId();
        var creator = identities.findAll().stream()
                .filter(identity -> identity.getProviderId().equals(fixture.providerId())
                        && identity.getTeamKey().equals(fixture.teamId())
                        && identity.getProviderUserKey().equals("creator"))
                .map(identity -> accounts.findById(
                                Objects.requireNonNull(identity.getAccount().getId()))
                        .orElseThrow())
                .findFirst()
                .orElseThrow();
        long creatorId = Objects.requireNonNull(creator.getId());
        var asSubject = Set.of(creatorId, fixture.collaboratorId());
        assertThat(selection.eligibleAccountIds(workspaceId, asSubject)).contains(creatorId);

        creator.setAiChoice(AiChoice.NO_AI);
        creator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(creator);

        assertThat(selection.eligibleAccountIds(workspaceId, asSubject)).containsExactly(fixture.collaboratorId());
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
    }

    @Test
    void aPermanentErasureFenceStillRefusesTheHumanStandingOfANoAiCollaborator() {
        var fixture = readableDocument("https://wiki.example.com");
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.setAiChoice(AiChoice.NO_AI);
        collaborator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(collaborator);
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();

        var erased = new IdentityRestriction();
        erased.setProviderId(fixture.providerId());
        erased.setProviderUserKey("collaborator");
        erased.setTeamKey(fixture.teamId());
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();

        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
    }

    @Test
    void theSameNativeSubjectInAnotherTeamDoesNotOwnOrSuppressThisDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        var foreign = accounts.save(new Account("Other team collaborator"));
        foreign.setAiChoice(AiChoice.NO_AI);
        foreign.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(foreign);
        var nativeIdentity = new Identity();
        nativeIdentity.setAccount(foreign);
        nativeIdentity.setProviderId(fixture.providerId());
        nativeIdentity.setProviderUserKey("collaborator");
        nativeIdentity.setTeamKey("other-" + fixture.teamId());
        nativeIdentity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(nativeIdentity);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
        var captured = resolver.capture(resolver.pin(fixture.item(), null), request());
        assertThat(captured.files()).containsKey(DocumentContentSource.BODY_KEY);
        long foreignWorkspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("doc-foreign-" + UUID.randomUUID()))
                .getId();
        assertUnavailable(
                new ItemRef(
                        foreignWorkspace,
                        fixture.item().itemId(),
                        DocumentEvents.DOCUMENT,
                        fixture.item().sourceId(),
                        null,
                        null),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    private ReadableDocument readableDocument(String serverUrl) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("doc-source-" + UUID.randomUUID()));
        String team = UUID.randomUUID().toString();
        var connection = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                team,
                new ConnectionConfig.OutlineConfig(serverUrl, null, null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.OUTLINE, serverUrl)));
        long providerId = Objects.requireNonNull(provider.getId());
        human(workspace, providerId, team, "creator");
        long collaborator = human(workspace, providerId, team, "collaborator");
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId("document");
        document.setSlug("document");
        document.setTitle("Complete document");
        document.setCollectionId("collection");
        document.setBodyMarkdown("Complete document body");
        document.setContentHash("full-body-hash");
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Creator");
        document.setCollaboratorSubjects(List.of("collaborator"));
        document = documents.saveAndFlush(document);
        var item = items.upsert(
                new ItemRegistration(workspace.getId(), DocumentEvents.DOCUMENT, document.getId(), null, null));
        return new ReadableDocument(item, collaborator, providerId, team);
    }

    private long human(Workspace workspace, long providerId, String team, String subject) {
        var account = accounts.save(new Account("Human " + subject));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(subject);
        identity.setTeamKey(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long accountId = Objects.requireNonNull(account.getId());
        memberships.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        return accountId;
    }

    private static CaptureRequest request() {
        return new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(DocumentContentSource.SOURCE), "3.1.0", 3);
    }

    private record ReadableDocument(ItemRef item, long collaboratorId, long providerId, String teamId) {}

    @Test
    void equivalentProviderSpellingCannotBypassACollaboratorsAccountDeletion() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();
        String alternateUrl = "https://WIKI.example.com:443/";
        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, alternateUrl));
        connection.setConfig(new ConnectionConfig.OutlineConfig(alternateUrl, null, null, Set.of()));
        connections.saveAndFlush(connection);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.startDeletion(Instant.now());
        accounts.saveAndFlush(collaborator);

        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        var capture = resolver.capture(pinned, request());
        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.stateOverrides())
                .containsEntry(
                        DocumentContentSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.ACCESS_NOT_PERMITTED));
    }

    @Test
    void anAccountSuppressedByTheErasureOfItsOtherIdentityHidesTheDocumentAndItsLabel() {
        var fixture = readableDocument("https://wiki.example.com");
        String githubUrl = "https://github.example.test";
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, githubUrl)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, githubUrl)));
        var other = new Identity();
        other.setAccount(accounts.findById(fixture.collaboratorId()).orElseThrow());
        other.setProviderId(Objects.requireNonNull(github.getId()));
        other.setProviderUserKey("4711");
        identities.saveAndFlush(other);
        long workspaceId = fixture.item().workspaceId();
        assertThat(resolver.labels(workspaceId, List.of(fixture.item())))
                .containsKey(fixture.item().itemId());

        // The erasure names the person's other identity: the account is suppressed all the same.
        var erased = new IdentityRestriction();
        erased.setProviderId(Objects.requireNonNull(github.getId()));
        erased.setProviderUserKey("4711");
        erased.setTeamKey("");
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();

        assertThat(resolver.labels(workspaceId, List.of(fixture.item()))).isEmpty();
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void aSubjectLinkedToTwoAccountsHidesTheDocumentWhenEitherAccountIsSuppressed() {
        var fixture = readableDocument("https://wiki.example.com");
        // The same Outline subject also links, without a team, to a second account.
        var second = accounts.save(new Account("Second account of the collaborator"));
        var teamless = new Identity();
        teamless.setAccount(second);
        teamless.setProviderId(fixture.providerId());
        teamless.setProviderUserKey("collaborator");
        identities.saveAndFlush(teamless);
        String githubUrl = "https://github.example.test";
        var github = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, githubUrl)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, githubUrl)));
        var other = new Identity();
        other.setAccount(second);
        other.setProviderId(Objects.requireNonNull(github.getId()));
        other.setProviderUserKey("4712");
        identities.saveAndFlush(other);
        long workspaceId = fixture.item().workspaceId();
        assertThat(resolver.labels(workspaceId, List.of(fixture.item())))
                .containsKey(fixture.item().itemId());

        var erased = new IdentityRestriction();
        erased.setProviderId(Objects.requireNonNull(github.getId()));
        erased.setProviderUserKey("4712");
        erased.setTeamKey("");
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();

        assertThat(resolver.labels(workspaceId, List.of(fixture.item()))).isEmpty();
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void anotherApprovedConnectionCannotPermitAnUnapprovedDocumentOrigin() {
        var fixture = readableDocument("https://unapproved.example.com");
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();
        var approved = new Connection(
                connection.getWorkspace(),
                IntegrationKind.OUTLINE,
                "approved-" + fixture.teamId(),
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        ConnectionFixtures.reachState(approved, IntegrationState.ACTIVE);
        connections.saveAndFlush(approved);
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, "https://wiki.example.com")
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://wiki.example.com"));
        }

        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
    }

    @Test
    void shouldNameADocumentsCollectionByItsNameAndNeverByItsUrlId() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("document-identity"));
        long workspaceId = workspace.getId();
        long connectionId =
                OutlineTestFixtures.connection(connections, workspace).getId();
        collection(workspaceId, connectionId, "col-named", "Engineering", "hK3pQ9xZ2a");
        collection(workspaceId, connectionId, "col-unnamed", null, "Zq81mNw3Lk");
        OutlineDocument named =
                document(workspaceId, connectionId, "doc-named", "col-named", "hK3pQ9xZ2a", "Deployment runbook");
        OutlineDocument unnamed = document(workspaceId, connectionId, "doc-unnamed", "col-unnamed", "Zq81mNw3Lk", " ");
        OutlineDocument orphaned =
                document(workspaceId, connectionId, "doc-orphaned", "col-gone", "Pp09aaBbCc", "Old notes");

        Map<Long, ItemLabel> resolved = resolver.labels(
                workspaceId,
                List.of(item(workspaceId, named), item(workspaceId, unnamed), item(workspaceId, orphaned)));

        ItemLabel inNamedCollection = Objects.requireNonNull(resolved.get(named.getId()));
        assertThat(inNamedCollection.title()).isEqualTo("Deployment runbook");
        assertThat(inNamedCollection.container()).isEqualTo("Engineering");

        ItemLabel inUnnamedCollection = Objects.requireNonNull(resolved.get(unnamed.getId()));
        assertThat(inUnnamedCollection.title()).isEqualTo("Document");
        assertThat(inUnnamedCollection.container())
                .as("a collection with no captured name")
                .isNull();

        assertThat(Objects.requireNonNull(resolved.get(orphaned.getId())).container())
                .as("a collection the mirror no longer holds")
                .isNull();
    }

    private static ItemRef item(long workspaceId, OutlineDocument document) {
        return new ItemRef(workspaceId, document.getId(), DocumentEvents.DOCUMENT, document.getId(), null, null);
    }

    private void collection(
            long workspaceId, long connectionId, String collectionId, @Nullable String name, String urlId) {
        OutlineCollection collection = new OutlineCollection();
        collection.setWorkspaceId(workspaceId);
        collection.setConnectionId(connectionId);
        collection.setCollectionId(collectionId);
        collection.setName(name);
        collection.setUrlId(urlId);
        collections.save(collection);
    }

    private OutlineDocument document(
            long workspaceId,
            long connectionId,
            String documentId,
            String collectionId,
            String collectionSlug,
            String title) {
        OutlineDocument doc = new OutlineDocument();
        doc.setWorkspaceId(workspaceId);
        doc.setConnectionId(connectionId);
        doc.setDocumentId(documentId);
        doc.setCollectionId(collectionId);
        doc.setCollectionSlug(collectionSlug);
        doc.setSlug(documentId);
        doc.setTitle(title);
        return documents.save(doc);
    }

    private void assertUnavailable(ItemRef item, ItemCaptureCode code) {
        assertThatThrownBy(() -> resolver.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
