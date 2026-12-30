package de.tum.cit.aet.hephaestus.work.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.outline.manifest.OutlineOperations;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com,https://docs.example.com"
        })
class DocumentItemSourceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DocumentItemSource resolver;

    @Autowired
    private OutlineReferences references;

    @Autowired
    private OutlineOperations operations;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private PersonAiChoices choices;

    @Autowired
    private JdbcTemplate jdbc;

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
    private ItemIndexService items;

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
        var doc = documents.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var connection = connections.findById(doc.getConnectionId()).orElseThrow();
        var selection = new OutlineCollection();
        selection.setWorkspaceId(workspace);
        selection.setConnectionId(connection.getId());
        selection.setCollectionId(doc.getCollectionId());
        selection.setName("Design");
        collections.saveAndFlush(selection);
        var now = collections.databaseNow();
        selection.recordTeamAccess(selection.selection(), now.minusSeconds(30), "read");
        var listing = selection.selection();
        doc.setOutlineRevision(3L);
        doc.setPublishedAt(now.minusSeconds(90));
        doc.setOutlineUpdatedAt(now.minusSeconds(60));
        documents.saveAndFlush(doc);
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
        var request = new EvidenceReader.Request(item, account, version, now, Map.of(), citation, false);
        var access = new Access(workspace, account, "mentor", "turn", 1, "PERSONAL");
        assertThat(references.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
        assertThat(selection.confirmReader(
                        listing,
                        "collaborator",
                        connection.getLifecycleGeneration(),
                        connection.getCredentialsGeneration()))
                .isTrue();
        collections.saveAndFlush(selection);
        assertThat(references.preview(workspace, account, List.of(item))).isEmpty();
        assertThat(documents.confirmListed(
                        workspace,
                        connection.getId(),
                        doc.getCollectionId(),
                        selection.getId(),
                        listing.generation(),
                        new Long[] {doc.getId()},
                        new Long[] {doc.getVersion()}))
                .containsExactly(doc.getId());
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
        assertThat(references.read(request)).isInstanceOf(EvidencePiece.Passage.class);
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
        var paused = collections.findById(selection.getId()).orElseThrow();
        paused.setState(OutlineCollection.MirrorState.PAUSED);
        collections.saveAndFlush(paused);
        assertThat(operations.authorize(access, item, version)).isEmpty();
        assertThat(references.preview(workspace, account, List.of(item))).isEmpty();
        assertThat(references.read(request)).isEqualTo(EvidencePiece.UNAVAILABLE);
    }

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
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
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

    @Test
    void aContextualCollaboratorsAccountChoiceWithholdsTheWholePinnedDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var pinned = resolver.pin(fixture.item(), null);
        var captured = resolver.capture(pinned, request());
        assertThat(new String(
                        Objects.requireNonNull(captured.files().get(DocumentContentSource.BODY_KEY)),
                        StandardCharsets.UTF_8))
                .isEqualTo("Complete document body");
        assertThat(pinned.roles())
                .singleElement()
                .satisfies(role -> assertThat(role.identity().teamId()).isEqualTo(fixture.teamId()));
        var collaborator = accounts.findById(fixture.collaboratorId()).orElseThrow();
        collaborator.setAiChoice(AiChoice.NO_AI);
        collaborator.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(collaborator);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        var withheld = resolver.capture(pinned, request());
        assertThat(withheld.files()).isEmpty();
        assertThat(withheld.completeness()).isEmpty();
        assertThat(withheld.stateOverrides())
                .containsEntry(
                        DocumentContentSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.ACCESS_NOT_PERMITTED));
    }

    private enum WriterCase {
        NO_ACCOUNT(false),
        UNCLAIMED_ACCOUNT(false),
        NO_CHOICE(false),
        ANOTHER_CHOICE(false),
        NO_AI(true),
        NO_AI_BEHIND_A_DISABLED_LINK(true),
        NO_AI_AT_ANOTHER_ADDRESS_OF_THE_TEAM(true),
        NO_AI_IN_ANOTHER_TEAM(false),
        JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI(true),
        LINKED_TO_TWO_ACCOUNTS(true),
        BLOCKED_WITH_NO_AI(true),
        ERASED(true),
        ERASED_WITHOUT_A_TEAM(true),
        ERASED_BY_ANOTHER_IDENTITY(true),
        ACCOUNT_BEING_DELETED(true),
        DELETED_AT_ANOTHER_ADDRESS_OF_THE_TEAM(false);

        private final boolean refuses;

        WriterCase(boolean refuses) {
            this.refuses = refuses;
        }
    }

    /**
     * The check before a call refuses a writer exactly when a new capture does not hold their words.
     */
    @ParameterizedTest
    @EnumSource(WriterCase.class)
    void aNewCaptureHoldsOnlyTheWritersThatTheCheckBeforeACallPermits(WriterCase given) {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var before = writersOfACapture(pinned);
        assertThat(before).extracting(PersonCopyIdentity::subject).containsExactlyInAnyOrder("creator", "collaborator");
        assertThat(choices.anyRefusesAi(before)).isFalse();

        arrange(given, fixture);

        var again = writersOfACapture(pinned);
        if (given.refuses) assertThat(again).isEmpty();
        else assertThat(again).containsExactlyInAnyOrderElementsOf(before);
        assertThat(choices.anyRefusesAi(before)).isEqualTo(given.refuses);
    }

    private void arrange(WriterCase given, ReadableDocument fixture) {
        long writer = fixture.collaboratorId();
        long provider = fixture.providerId();
        String team = fixture.teamId();
        Objects.requireNonNull(entities).flush();
        switch (given) {
            case NO_CHOICE -> {}
            case NO_ACCOUNT -> jdbc.update("DELETE FROM identity WHERE account_id=?", writer);
            case UNCLAIMED_ACCOUNT -> {
                jdbc.update("DELETE FROM identity WHERE account_id=?", writer);
                link(Account.unclaimed("Writer"), provider, "collaborator", team);
            }
            case ANOTHER_CHOICE -> choose(writer, AiChoice.CLOUD);
            case NO_AI -> choose(writer, AiChoice.NO_AI);
            case NO_AI_BEHIND_A_DISABLED_LINK -> {
                choose(writer, AiChoice.NO_AI);
                jdbc.update("UPDATE identity SET disabled_at=now() WHERE account_id=?", writer);
            }
            case NO_AI_AT_ANOTHER_ADDRESS_OF_THE_TEAM ->
                choose(anotherAccount(outline("https://docs.example.com"), team), AiChoice.NO_AI);
            case NO_AI_IN_ANOTHER_TEAM -> choose(anotherAccount(provider, "other-" + team), AiChoice.NO_AI);
            case JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI -> {
                var older = accounts.saveAndFlush(new Account("Older"));
                choose(Objects.requireNonNull(older.getId()), AiChoice.NO_AI);
                jdbc.update("UPDATE identity SET account_id=? WHERE account_id=?", older.getId(), writer);
            }
            case LINKED_TO_TWO_ACCOUNTS -> anotherAccount(outline("https://WIKI.example.com:443/"), team);
            case BLOCKED_WITH_NO_AI -> {
                choose(writer, AiChoice.NO_AI);
                status(writer, Account.Status.BLOCKED);
            }
            case ERASED -> restrict(provider, "collaborator", team);
            case ERASED_WITHOUT_A_TEAM -> restrict(provider, "collaborator", "");
            case ERASED_BY_ANOTHER_IDENTITY -> {
                long other = outline("https://docs.example.com");
                link(accounts.findById(writer).orElseThrow(), other, "former", team);
                restrict(other, "former", team);
            }
            case ACCOUNT_BEING_DELETED -> status(writer, Account.Status.DELETING);
            case DELETED_AT_ANOTHER_ADDRESS_OF_THE_TEAM ->
                status(anotherAccount(outline("https://docs.example.com"), team), Account.Status.DELETING);
        }
        Objects.requireNonNull(entities).clear();
    }

    /** Another account that links the collaborator's user ID. */
    private long anotherAccount(long provider, String team) {
        return link(new Account("Other"), provider, "collaborator", team);
    }

    private long link(Account account, long provider, String subject, String team) {
        var saved = accounts.saveAndFlush(account);
        var identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(provider);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }

    private long outline(String url) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, url)))
                .getId());
    }

    private void choose(long accountId, AiChoice choice) {
        jdbc.update("UPDATE account SET ai_choice=?,ai_choice_at=now() WHERE id=?", choice.name(), accountId);
    }

    private void status(long accountId, Account.Status status) {
        jdbc.update("UPDATE account SET status=? WHERE id=?", status.name(), accountId);
    }

    private void restrict(long provider, String subject, String team) {
        var erased = new IdentityRestriction();
        erased.setProviderId(provider);
        erased.setProviderUserKey(subject);
        erased.setProviderTeamId(team);
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();
    }

    /** An expected difference: a block is no choice about AI. */
    @Test
    void aBlockWithholdsTheDocumentThatTheCheckBeforeACallStillPermits() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var before = writersOfACapture(pinned);

        Objects.requireNonNull(entities).flush();
        status(fixture.collaboratorId(), Account.Status.BLOCKED);
        Objects.requireNonNull(entities).clear();

        assertThat(writersOfACapture(pinned)).isEmpty();
        assertThat(choices.anyRefusesAi(before)).isFalse();
    }

    private List<PersonCopyIdentity> writersOfACapture(ItemSnapshot pinned) {
        try (var copied = recorder.begin()) {
            resolver.capture(pinned, request());
            return copied.writers();
        }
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
        jdbc.update(
                "UPDATE outline_document SET archived_at=now() WHERE id=?",
                fixture.item().sourceId());
        Objects.requireNonNull(entities).clear();
        assertThat(resolver.currentState(fixture.item())).isEqualTo(Map.of("state", "ARCHIVED"));
    }

    /** Staff read the answer to an event or a request from this code alone. */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldRefuseADocumentForNoAiWithTheCodeOfALostConnection(boolean content) {
        var refused = readableDocument("https://wiki.example.com");
        var disconnected = readableDocument("https://wiki.example.com");
        Objects.requireNonNull(entities).flush();
        if (!content) {
            dropContent(refused);
            dropContent(disconnected);
        }
        choose(refused.collaboratorId(), AiChoice.NO_AI);
        jdbc.update(
                "UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=?",
                disconnected.item().workspaceId());
        Objects.requireNonNull(entities).clear();

        assertUnavailable(refused.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertUnavailable(disconnected.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThatThrownBy(() -> resolver.currentState(disconnected.item()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
    }

    private void dropContent(ReadableDocument fixture) {
        jdbc.update(
                "UPDATE outline_document SET body_markdown=NULL,content_hash=NULL WHERE id=?",
                fixture.item().sourceId());
    }

    @Test
    void aContextualCollaboratorsNoAiChoiceStillLetsAHumanStandingCountTheDocument() {
        var fixture = readableDocument("https://wiki.example.com");
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        var pinned = resolver.pin(fixture.item(), null);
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
        assertThat(resolver.capture(pinned, request()).files()).isEmpty();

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
        erased.setProviderId(fixture.providerId());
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
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        document.setCollaboratorSubjects(null);
        documents.saveAndFlush(document);
        assertThat(resolver.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
        var captured = resolver.capture(resolver.pin(fixture.item(), null), request());
        assertThat(new String(
                        Objects.requireNonNull(captured.files().get(DocumentContentSource.BODY_KEY)),
                        StandardCharsets.UTF_8))
                .contains("Complete document body");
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
        nativeIdentity.setProviderTeamId("other-" + fixture.teamId());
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

    @Test
    void shouldKeepDocumentItemsSeparateWhenAnotherSourceUsesTheSameRowNumber() {
        var current = readableDocument("https://wiki.example.com").item();
        long workspace = current.workspaceId();
        long id = Objects.requireNonNull(current.sourceId());
        var other = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                new OutlineConfig(
                        "https://elsewhere.example.test", UUID.randomUUID().toString()));
        ConnectionFixtures.reachState(other, ConnectionState.DISCONNECTED);
        long earlier = connections.saveAndFlush(other).getId();
        var registration = new ItemRegistration(workspace, DocumentEvents.DOCUMENT, id, null, null);
        var peer = items.importRoot(registration, earlier);
        assertThat(peer.itemId()).isNotEqualTo(current.itemId());
        assertThat(peer.sourceTool()).isEqualTo("OUTLINE");
        assertThat(items.findOnConnection(workspace, earlier, DocumentEvents.DOCUMENT.value(), id))
                .contains(peer);
        assertThat(items.findSource(workspace, DocumentEvents.DOCUMENT.value(), id))
                .isEmpty();
        var key = new ItemIndexService.Source(DocumentEvents.DOCUMENT.value(), id, earlier);
        assertThat(items.idsOfSources(workspace, List.of(key))).containsOnlyKeys(peer.itemId());
        assertThat(resolver.labels(workspace, List.of(current, peer))).containsOnlyKeys(current.itemId());
        assertThat(resolver.permits(peer, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertUnavailable(peer, ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThat(items.remove(workspace, peer.itemId(), Instant.now())).isTrue();
        assertThat(items.find(workspace, current.itemId()).orElseThrow().removed())
                .isFalse();
        assertThat(resolver.permits(current, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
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
        var item = items.importRoot(
                new ItemRegistration(workspace.getId(), DocumentEvents.DOCUMENT, document.getId(), null, null),
                connection.getId());
        return new ReadableDocument(item, collaborator, providerId, team);
    }

    private long human(Workspace workspace, long providerId, String team, String subject) {
        var account = accounts.save(new Account("Human " + subject));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long accountId = Objects.requireNonNull(account.getId());
        memberships.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        return accountId;
    }

    private static CaptureRequest request() {
        return new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(DocumentContentSource.SOURCE), "3.4.0", 3);
    }

    private record ReadableDocument(ItemRef item, long collaboratorId, long providerId, String teamId) {}

    @Test
    void equivalentProviderSpellingCannotBypassKnownCollaboratorNoAi() {
        var fixture = readableDocument("https://wiki.example.com");
        var pinned = resolver.pin(fixture.item(), null);
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        var connection = connections.findById(document.getConnectionId()).orElseThrow();
        String alternateUrl = "https://WIKI.example.com:443/";
        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, alternateUrl));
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
        var capture = resolver.capture(pinned, request());
        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.stateOverrides())
                .containsEntry(
                        DocumentContentSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.ACCESS_NOT_PERMITTED));
    }

    @Test
    void shouldNotPermitADocumentOfAFormerConnectionWhenAnApprovedConnectionFollows() {
        var fixture = readableDocument("https://unapproved.example.com");
        var document = documents
                .findById(Objects.requireNonNull(fixture.item().sourceId()))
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
        return new ItemRef(
                workspaceId,
                document.getId(),
                DocumentEvents.DOCUMENT,
                document.getId(),
                null,
                null,
                document.getConnectionId(),
                "OUTLINE");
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
