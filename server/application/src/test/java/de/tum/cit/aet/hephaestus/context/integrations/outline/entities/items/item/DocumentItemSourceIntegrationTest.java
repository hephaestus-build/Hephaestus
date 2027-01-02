package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.declaration.OutlineOperations;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional("fixtureTransactionManager")
@WithOutline
class DocumentItemSourceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DocumentItemSource resolver;

    @Autowired
    private OutlineReferences references;

    @Autowired
    private OutlineOperations operations;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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

    @PersistenceContext
    private @Nullable EntityManager entities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldRequireTheReadersCurrentListingForThePreviewPassageAndPersonalEvidence() {
        var fixture = readableDocument("https://wiki.example.com");
        var item = fixture.item();
        long workspace = item.workspaceId();
        long account = fixture.collaboratorId();
        var doc = documents
                .findByWorkspaceIdAndId(item.workspaceId(), Objects.requireNonNull(documents.mirrorId(item)))
                .orElseThrow();
        var connection = connections.findById(doc.getConnectionId()).orElseThrow();
        var selection = new OutlineCollection();
        selection.setWorkspaceId(workspace);
        selection.setConnectionId(connection.getId());
        selection.setCollectionId(doc.getCollectionId());
        selection.setName("Design");
        databaseTestUtils.saveInWorkspace(workspace, collections, selection);
        var now = collections.databaseNow();
        selection.recordAccess(selection.selection(), now.minusSeconds(30), "read");
        var listing = selection.selection();
        doc.setOutlineRevision(3L);
        doc.setPublishedAt(now.minusSeconds(90));
        doc.setOutlineUpdatedAt(now.minusSeconds(60));
        databaseTestUtils.saveInWorkspace(workspace, documents, doc);
        var pin = resolver.pin(item, null);
        var version = pin.version().value();
        var citation = new EvidenceReader.Citation(
                DocumentContentSource.SOURCE,
                "item/document.md",
                null,
                null,
                1,
                1,
                "document body",
                CanonicalDigest.sha256Hex("Complete document body"));
        var request = new EvidenceReader.Request(item, account, version, now, Set.of(), citation, false);
        var access = new Access(workspace, account, "review", "review", 1, "PERSONAL");
        assertThat(references.readPassage(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        assertThat(selection.confirmAccess(
                        listing, connection.getLifecycleGeneration(), connection.getCredentialsGeneration()))
                .isTrue();
        databaseTestUtils.saveInWorkspace(workspace, collections, selection);
        assertThat(references.preview(workspace, account, List.of(item))).isEmpty();
        assertThat(documents.confirmListed(
                        workspace, connection.getId(), listing, new Long[] {doc.getId()}, new Long[] {doc.getVersion()
                        }))
                .containsExactly(doc.getId());
        OutlineTestFixtures.allow(jdbc, connection, doc, "collaborator");
        Objects.requireNonNull(entities).clear();
        var preview = Objects.requireNonNull(
                references.preview(workspace, account, List.of(item)).get(item.itemId()));
        assertThat(preview.revision()).isEqualTo("3");
        assertThat(preview.lastActivityAt()).isEqualTo(doc.getOutlineUpdatedAt());
        assertThat(preview.reference())
                .isInstanceOfSatisfying(
                        ProviderReference.Visible.class,
                        ref -> assertThat(ref.place())
                                .isInstanceOfSatisfying(
                                        ProviderReference.VisiblePlace.class,
                                        place -> assertThat(place.title()).isEqualTo("Design")));
        assertThat(references.readPassage(request)).isInstanceOf(EvidencePiece.Passage.class);
        assertThat(operations.authorize(access, item, version)).isPresent();
        assertThat(operations.read(access, pin)).singleElement().satisfies(section -> {
            assertThat(section.scope()).isEqualTo("document");
            assertThat(section.status()).isEqualTo("complete");
            assertThat(section.entries()).singleElement().satisfies(entry -> {
                assertThat(entry.path()).isEqualTo("item/document.md");
                assertThat(entry.text()).isEqualTo("Complete document body");
                assertThat(entry.side()).isNull();
            });
        });
        var paused = collections
                .findByWorkspaceIdAndId(selection.getWorkspaceId(), selection.getId())
                .orElseThrow();
        paused.setState(OutlineCollection.MirrorState.PAUSED);
        databaseTestUtils.saveInWorkspace(workspace, collections, paused);
        assertThat(operations.authorize(access, item, version)).isEmpty();
        assertThat(references.preview(workspace, account, List.of(item))).isEmpty();
        assertThat(references.readPassage(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

    @Test
    void shouldKeepTheTransactionUsableWhenThePinnedSourceChanged() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        document.setContentHash("changed-after-pin");
        databaseTestUtils.saveInWorkspace(fixture.item().workspaceId(), documents, document);

        var rollbackOnly = new TransactionTemplate(transactions).execute(status -> {
            assertThatThrownBy(() -> resolver.pin(pinned.item(), pinned.version()))
                    .isInstanceOf(ItemCaptureException.class);
            return status.isRollbackOnly();
        });

        assertThat(rollbackOnly).isFalse();
        Objects.requireNonNull(entities).clear();
        assertThat(documents
                        .findByWorkspaceIdAndId(
                                fixture.item().workspaceId(),
                                Objects.requireNonNull(documents.mirrorId(fixture.item())))
                        .orElseThrow()
                        .getContentHash())
                .isEqualTo("changed-after-pin");
    }

    @Test
    void shouldStopAsRemovedWorkWhenOutlineDeletedTheDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        // A tombstone also drops the body and the people it names (ck_outline_document_tombstone).
        document.setDeletedAt(Instant.now());
        document.setBodyMarkdown(null);
        document.setContentHash(null);
        document.setCreatedBySubject(null);
        document.setUpdatedBySubject(null);
        document.getCollaboratorSubjects().clear();
        databaseTestUtils.saveInWorkspace(fixture.item().workspaceId(), documents, document);

        assertThatThrownBy(() -> resolver.pin(fixture.item(), null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
        assertThatThrownBy(() -> resolver.currentState(fixture.item()))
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
    void shouldRefuseTheDocumentWhileItsConnectionIsDisconnected() {
        var fixture = readableDocument("https://wiki.example.com");
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection = connections.saveAndFlush(connection);

        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
    }

    private void choose(long accountId, AiChoice choice) {
        fixtureRows.update("UPDATE account SET ai_choice=?,ai_choice_at=now() WHERE id=?", choice.name(), accountId);
    }

    /** The facts page of a document reads this state, so it must not tell what a person chose. */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldStateTheStoredDocumentWhateverItsWriterChose(boolean content) {
        var fixture = readableDocument("https://wiki.example.com");
        Objects.requireNonNull(entities).flush();
        if (!content) dropContent(fixture);

        assertThat(resolver.currentState(fixture.item())).isEqualTo(Map.of("state", "ACTIVE"));
        for (var choice : AiChoice.values()) {
            choose(fixture.collaboratorId(), choice);
            Objects.requireNonNull(entities).clear();
            assertThat(resolver.currentState(fixture.item())).as("%s", choice).isEqualTo(Map.of("state", "ACTIVE"));
        }
        fixtureRows.update(
                "UPDATE outline.document SET archived_at=now() WHERE workspace_id=? AND id=?",
                fixture.item().workspaceId(),
                documents.mirrorId(fixture.item()));
        Objects.requireNonNull(entities).clear();
        assertThat(resolver.currentState(fixture.item())).isEqualTo(Map.of("state", "ARCHIVED"));
    }

    /** Staff read the answer to an event or a request from this code alone. */
    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "true,false", "false,false"})
    void shouldRefuseADocumentForNoAiWithTheCodeOfALostConnection(boolean content, boolean disconnected) {
        var fixture = readableDocument("https://wiki.example.com");
        Objects.requireNonNull(entities).flush();
        if (!content) dropContent(fixture);
        if (disconnected) {
            fixtureRows.update(
                    "UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=?",
                    fixture.item().workspaceId());
        } else {
            choose(fixture.collaboratorId(), AiChoice.NO_AI);
        }
        Objects.requireNonNull(entities).clear();

        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        if (disconnected)
            assertThatThrownBy(() -> resolver.currentState(fixture.item()))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
    }

    private void dropContent(ReadableDocument fixture) {
        fixtureRows.update(
                "UPDATE outline.document SET body_markdown=NULL,content_hash=NULL WHERE workspace_id=? AND id=?",
                fixture.item().workspaceId(),
                documents.mirrorId(fixture.item()));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aContextualCollaboratorsNoAiChoiceStillLetsAHumanStandingCountTheDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        OrganizationJobs.workspace(fixture.item().workspaceId()).run(() -> checkHumanStanding(fixture));
        var unapproved = readableDocument("https://unapproved.example.com");
        OrganizationJobs.workspace(unapproved.item().workspaceId())
                .run(() -> assertThat(resolver.permits(
                                unapproved.item(),
                                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                                SourceReadAudience.HUMAN_RECORDED_STANDING))
                        .isFalse());
    }

    private void checkHumanStanding(ReadableDocument fixture) {
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        assertThat(resolver.pin(fixture.item(), null).item()).isEqualTo(fixture.item());
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.setAiChoice(AiChoice.NO_AI);
        collaborator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(collaborator);

        for (var purpose : SourceUsePurpose.values()) {
            assertThat(resolver.permits(fixture.item(), purpose)).isFalse();
            assertThat(resolver.permits(fixture.item(), purpose, SourceReadAudience.PROCESSING))
                    .isFalse();
        }
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();
        // The human read opens no capture: the document body stays withheld.

        long foreignWorkspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("doc-human-" + UUID.randomUUID()))
                .getId();
        assertThat(resolver.permits(
                        new ItemRef(foreignWorkspace, fixture.item().itemId(), DocumentEvents.DOCUMENT, null),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                        human))
                .isFalse();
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
        erased.setServerId(fixture.serverId());
        erased.setProviderUserKey("collaborator");
        erased.setProviderTeamId(fixture.teamId());
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();

        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
    }

    @Test
    void shouldWithholdTheDocumentFromTheAiUntilTheErasureTakesTheCollaboratorOffIt() {
        var fixture = readableDocument("https://wiki.example.com");
        var erased = new IdentityRestriction();
        erased.setServerId(fixture.serverId());
        erased.setProviderUserKey("collaborator");
        erased.setProviderTeamId(fixture.teamId());
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();
        // While the row still names the person, no AI read gets the document or the person's name.
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();

        // The erasure takes the person off the document. The team's words stay readable to the AI.
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        document.getCollaboratorSubjects().clear();
        databaseTestUtils.saveInWorkspace(fixture.item().workspaceId(), documents, document);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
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
        nativeIdentity.setServerId(fixture.serverId());
        nativeIdentity.setProviderUserKey("collaborator");
        nativeIdentity.setProviderTeamId("other-" + fixture.teamId());
        nativeIdentity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(nativeIdentity);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
        long foreignWorkspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("doc-foreign-" + UUID.randomUUID()))
                .getId();
        assertUnavailable(
                new ItemRef(foreignWorkspace, fixture.item().itemId(), DocumentEvents.DOCUMENT, null),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    private ReadableDocument readableDocument(String serverUrl) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("doc-source-" + UUID.randomUUID()));
        String team = UUID.randomUUID().toString();
        var connection = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(serverUrl, team));

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.OUTLINE, serverUrl)));
        long serverId = Objects.requireNonNull(provider.getId());
        human(workspace, serverId, team, "creator");
        long collaborator = human(workspace, serverId, team, "collaborator");
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId("document");
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        // WorkFixtures registers the server through JDBC. Later connection updates must keep that registration.
        var session = Objects.requireNonNull(entities);
        if (session.contains(connection)) session.refresh(connection);
        document.setSlug("document");
        document.setTitle("Complete document");
        document.setCollectionId("collection");
        document.setBodyMarkdown("Complete document body");
        document.setContentHash("full-body-hash");
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Creator");
        document.setCollaboratorSubjects(List.of("collaborator"));
        document = databaseTestUtils.saveInWorkspace(workspace.getId(), documents, document);
        var item = item(workspace.getId(), document);
        return new ReadableDocument(item, collaborator, serverId, team);
    }

    private long human(Workspace workspace, long serverId, String team, String subject) {
        var account = accounts.save(new Account("Human " + subject));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(serverId);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long accountId = Objects.requireNonNull(account.getId());
        memberships.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        return accountId;
    }

    private record ReadableDocument(ItemRef item, long collaboratorId, long serverId, String teamId) {}

    @Test
    void equivalentProviderSpellingCannotBypassKnownCollaboratorNoAi() {
        var fixture = readableDocument("https://wiki.example.com");
        assertThat(resolver.pin(fixture.item(), null).item()).isEqualTo(fixture.item());
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();
        String alternateUrl = "https://WIKI.example.com:443/";
        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.OUTLINE, alternateUrl))
                .map(IdentityProvider::getId)
                .contains(fixture.serverId());
        connection.setConfig(new OutlineConfig(alternateUrl, connection.getProviderAccountId()));
        connections.saveAndFlush(connection);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.setAiChoice(AiChoice.NO_AI);
        collaborator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(collaborator);

        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldNotPermitADocumentOfAFormerConnectionWhenAnApprovedConnectionFollows() {
        var fixture = readableDocument("https://unapproved.example.com");
        var document = documents
                .findByWorkspaceIdAndId(
                        fixture.item().workspaceId(), Objects.requireNonNull(documents.mirrorId(fixture.item())))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        var approved = new Connection(
                connection.getWorkspaceId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://wiki.example.com", "approved-" + fixture.teamId()));
        ConnectionFixtures.reachState(approved, ConnectionState.ACTIVE);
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

        ItemLabel inNamedCollection = Objects.requireNonNull(resolved.get(named.getItemId()));
        assertThat(inNamedCollection.title()).isEqualTo("Deployment runbook");
        assertThat(inNamedCollection.container()).isEqualTo("Engineering");

        ItemLabel inUnnamedCollection = Objects.requireNonNull(resolved.get(unnamed.getItemId()));
        assertThat(inUnnamedCollection.title()).isEqualTo("Document");
        assertThat(inUnnamedCollection.container())
                .as("a collection with no captured name")
                .isNull();

        assertThat(Objects.requireNonNull(resolved.get(orphaned.getItemId())).container())
                .as("a collection the mirror no longer holds")
                .isNull();
    }

    private static ItemRef item(long workspaceId, OutlineDocument document) {
        return new ItemRef(
                workspaceId,
                Objects.requireNonNull(document.getItemId()),
                DocumentEvents.DOCUMENT,
                document.getConnectionId());
    }

    private void collection(
            long workspaceId, long connectionId, String collectionId, @Nullable String name, String urlId) {
        OutlineCollection collection = new OutlineCollection();
        collection.setWorkspaceId(workspaceId);
        collection.setConnectionId(connectionId);
        collection.setCollectionId(collectionId);
        collection.setName(name);
        collection.setUrlId(urlId);
        databaseTestUtils.saveInWorkspace(workspaceId, collections, collection);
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
        doc.setItemId(WorkFixtures.supply(
                        doc.getWorkspaceId(), doc.getConnectionId(), DocumentEvents.DOCUMENT, doc.getDocumentId(), null)
                .itemId());
        doc.setCollectionId(collectionId);
        doc.setCollectionSlug(collectionSlug);
        doc.setSlug(documentId);
        doc.setTitle(title);
        return databaseTestUtils.saveInWorkspace(workspaceId, documents, doc);
    }

    private void assertUnavailable(ItemRef item, ItemCaptureCode code) {
        assertThatThrownBy(() -> resolver.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
