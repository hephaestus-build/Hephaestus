package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentProjector.ProjectedDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class DocumentItemSourceTest extends BaseUnitTest {
    private final OutlineDocumentRepository documents = mock(OutlineDocumentRepository.class);
    private final OutlineDocumentProjector projection = mock(OutlineDocumentProjector.class);
    private final Outline activeServers = mock(Outline.class);
    private final OutlineDocumentPermission permission = mock(OutlineDocumentPermission.class);
    private final ItemRef item = new ItemRef(7L, 41L, DocumentEvents.DOCUMENT, 21L);
    private final OutlineDocument document = new OutlineDocument();
    private final Server connection = OutlineClientFixture.server(
            21L, 7L, true, "https://wiki.example.com", "https://wiki.example.com", "team-a");
    private DocumentItemSource source;

    @BeforeEach
    void setUp() {
        source = new DocumentItemSource(
                documents,
                projection,
                new DocumentContentSource(JsonMapper.builder().build(), Clock.systemUTC()),
                JsonMapper.builder().build(),
                activeServers,
                permission);
    }

    @Test
    void labelsUseOnlyTheSelectedConnectionsOriginAndTheStoredDocumentSlug() {
        var label = mock(OutlineDocumentRepository.DocumentLabel.class);
        when(label.getId()).thenReturn(19L);
        when(label.getConnectionId()).thenReturn(21L);
        when(label.getTitle()).thenReturn("Queue limits");
        when(label.getSlug()).thenReturn("plan-1").thenReturn("../other");
        when(documents.bindings(7L, new Long[] {41L}))
                .thenReturn(List.of(new OutlineDocumentRepository.Binding(19L, 41L, 21L)));
        when(documents.findLabels(7L, List.of(19L))).thenReturn(List.of(label));
        when(activeServers.active(7L)).thenReturn(List.of(connection));

        var result = Objects.requireNonNull(source.labels(7L, List.of(item)).get(41L));
        assertThat(result.title()).isEqualTo("Queue limits");
        assertThat(result.url()).isEqualTo("https://wiki.example.com/doc/plan-1");
        assertThat(Objects.requireNonNull(source.labels(7L, List.of(item)).get(41L))
                        .url())
                .isNull();
    }

    private void owningDocument() {
        when(documents.mirrorId(item)).thenReturn(19L);
        when(documents.findAccess(7L, 19L))
                .thenReturn(Optional.of(new OutlineDocumentAccess(7L, 19L, 21L, null, null, new String[0], null)));
    }

    @Test
    void shouldRejectTheSameLocalDocumentNumberFromAnotherConnection() {
        owningDocument();
        var peer = new ItemRef(7L, 42L, new ItemKind("quillroom.document"), 22L);
        assertThat(source.supports(peer)).isFalse();
        var replaced = new ItemRef(7L, 43L, DocumentEvents.DOCUMENT, 22L);
        when(documents.mirrorId(replaced)).thenReturn(19L);
        assertThat(source.permits(replaced, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(source.permits(peer, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertCode(peer, ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(permission, projection, activeServers);
    }

    private void readyDocument() {
        owningDocument();
        when(activeServers.recorded(7L, 21L)).thenReturn(Optional.of(connection));
        when(activeServers.active(7L)).thenReturn(List.of(connection));
        document.setId(19L);
        document.setDocumentId("native-document");
        document.setWorkspaceId(7L);
        document.setConnectionId(21L);
        document.setCollectionId("selected");
        document.setContentHash("body-hash");
        document.setTitle("Document");
        document.setBodyMarkdown("Full body");
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(7L, 19L)).thenReturn(true);
        when(documents.findByWorkspaceIdAndIdForProjection(7L, connection, 19L)).thenReturn(Optional.of(document));
        when(permission.identities(7L, 19L)).thenReturn(List.of());
        when(permission.permits(7L, 19L)).thenReturn(true);
    }

    @Test
    void pinsTheSameVersionFromTheStoredOutlineRevisionWithoutOpeningTheBody() {
        readyDocument();
        document.setOutlineRevision(3L);
        when(documents.snapshot(7L, 21L, 19L)).thenReturn(Optional.of(OutlineDocumentSnapshot.of(document)));
        var current = source.currentVersion(item);
        assertThat(current).contains(source.pin(item, null).version());
        assertThat(current.orElseThrow().value()).startsWith("outline:3:");
    }

    @Test
    void archiveEndsWaitingReviewsWithoutGrantingARead() {
        owningDocument();
        document.setId(19L);
        document.setDocumentId("native-document");
        document.setCollectionId("selected");
        document.setContentHash("hash");
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(7L, 19L)).thenReturn(true);
        var live = OutlineDocumentSnapshot.of(document);
        document.setArchivedAt(Instant.EPOCH);
        var archived = OutlineDocumentSnapshot.of(document);
        when(documents.snapshot(7L, 21L, 19L)).thenReturn(Optional.of(live)).thenReturn(Optional.of(archived));
        assertThat(catchThrowableOfType(ItemCaptureException.class, () -> source.currentVersion(item))
                        .code())
                .isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThat(source.currentVersion(item)).contains(archived.itemVersion("hash"));
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(projection, activeServers);
    }

    @Test
    void shouldUseTheOwningConnectionAndWholeBodyWhenTheDocumentIsVisible() {
        readyDocument();
        when(projection.documentById(7L, 19L)).thenReturn(Optional.of(projected("Full body")));
        var pinned = source.pin(item, null);
        assertThat(Objects.requireNonNull(pinned.integration()).providerAccountId())
                .isEqualTo("team-a");
        var capture = source.capture(pinned, request());
        assertThat(new String(
                        Objects.requireNonNull(capture.files().get(DocumentContentSource.BODY_KEY)),
                        StandardCharsets.UTF_8))
                .isEqualTo("Full body");
        assertThat(capture.immutableIdentities())
                .containsEntry(DocumentContentSource.SOURCE, pinned.version().value());
        assertThat(capture.citableTexts())
                .extracting(CitableText::path)
                .contains("context/document.md", "context/document.json", "context/document.json#/title");
    }

    @Test
    void shouldWithholdAnotherNativeDocumentEvenWhenTheLocalIdAndBodyMatch() {
        readyDocument();
        document.setDocumentId("another-native-document");
        var pinned = source.pin(item, null);
        when(projection.documentById(7L, 19L)).thenReturn(Optional.of(projected("Full body")));
        assertThat(source.capture(pinned, request()).files()).isEmpty();
    }

    @Test
    void shouldRejectAnOldVersionWhenTheBodyChanges() {
        readyDocument();
        var pinned = source.pin(item, null);
        document.setContentHash("changed-body-hash");
        assertThatThrownBy(() -> source.capture(pinned, request())).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldWithholdEvidenceWhenAnyCreatorEditorOrCollaboratorIsDenied() {
        readyDocument();
        var pinned = source.pin(item, null);
        when(documents.findByWorkspaceIdAndIdForProjection(7L, connection, 19L)).thenReturn(Optional.empty());
        when(documents.existsByWorkspaceIdAndId(7L, 19L)).thenReturn(true);
        var capture = source.capture(pinned, request());
        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.completeness()).isEmpty();
        assertThat(capture.stateOverrides())
                .containsEntry(
                        DocumentContentSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.ACCESS_NOT_PERMITTED));
    }

    @Test
    void shouldReadNoDocumentOfAnOutlineThatIsNoLongerConnected() {
        readyDocument();
        var pinned = source.pin(item, null);
        when(activeServers.active(7L)).thenReturn(List.of());
        when(documents.existsByWorkspaceIdAndId(7L, 19L)).thenReturn(true);
        clearInvocations(documents);
        assertThat(source.capture(pinned, request()).files()).isEmpty();
        verify(documents, never()).findByWorkspaceIdAndIdForProjection(anyLong(), any(), anyLong());
    }

    @Test
    void shouldReportMissingContentAsUnavailableRatherThanAnEmptyBody() {
        readyDocument();
        var pinned = source.pin(item, null);
        when(projection.documentById(7L, 19L)).thenReturn(Optional.of(projected(null)));
        var capture = source.capture(pinned, request());
        assertThat(capture.files()).isEmpty();
        assertThat(capture.citableTexts()).isEmpty();
        assertThat(capture.stateOverrides())
                .containsEntry(
                        DocumentContentSource.SOURCE,
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE));
    }

    @Test
    void shouldSayAnItemOwnedByAnotherWorkspaceIsNotVisibleThere() {
        readyDocument();
        assertCode(new ItemRef(8L, 41L, DocumentEvents.DOCUMENT, null), ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayATombstonedDocumentIsRemovedNotInvisible() {
        readyDocument();
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(7L, 19L)).thenReturn(false);
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNotNull(7L, 19L)).thenReturn(true);
        assertCode(item, ItemCaptureCode.ITEM_REMOVED);
    }

    @Test
    void shouldSayADocumentNoLongerStoredIsNotVisibleNotRemoved() {
        readyDocument();
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(7L, 19L)).thenReturn(false);
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayADocumentItsPeopleWithheldIsNotVisibleNotRemoved() {
        readyDocument();
        when(permission.permits(7L, 19L)).thenReturn(false);
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldAnswerAsForADocumentItsPeopleWithheldWhenItsCreatorRefuses() {
        readyDocument();
        var pinned = source.pin(item, null);
        when(permission.permits(7L, 19L)).thenReturn(false);
        var withheld = catchThrowableOfType(ItemCaptureException.class, () -> source.pin(item, null));

        assertThat(catchThrowableOfType(ItemCaptureException.class, () -> source.hasOtherWriters(pinned, Set.of())))
                .hasMessage(withheld.getMessage())
                .returns(withheld.code(), ItemCaptureException::code);
    }

    @Test
    void shouldSayADocumentOfADisconnectedOutlineIsNotVisible() {
        readyDocument();
        var inactive = new Server(connection.connection(), false, connection.serverUrl(), connection.origin(), null);
        when(activeServers.recorded(7L, 21L)).thenReturn(Optional.of(inactive));
        assertThat(catchThrowableOfType(ItemCaptureException.class, () -> source.currentState(item)))
                .returns(ItemCaptureCode.ITEM_NOT_VISIBLE, ItemCaptureException::code);
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayADocumentWithoutContentIsNotReadyNotRemoved() {
        readyDocument();
        document.setContentHash(null);
        assertCode(item, ItemCaptureCode.SOURCE_NOT_READY);
    }

    private void assertCode(ItemRef ref, ItemCaptureCode code) {
        assertThatThrownBy(() -> source.pin(ref, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldCheckDocumentPermissionWithoutLoadingOrCopyingItsBody(SourceUsePurpose purpose) {
        owningDocument();
        when(permission.permits(7L, 19L)).thenReturn(true);
        when(documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(7L, 19L)).thenReturn(true);
        assertThat(source.kinds()).containsExactly(DocumentEvents.DOCUMENT);
        assertThat(source.permits(item, purpose)).isTrue();
        verify(documents, never()).findByWorkspaceIdAndIdForProjection(anyLong(), any(), anyLong());
        verify(projection, never()).documentById(anyLong(), anyLong());
    }

    @Test
    void shouldRefuseDocumentPermissionAfterConsentOrOriginAccessIsRemoved() {
        owningDocument();
        when(permission.permits(7L, 19L)).thenReturn(false);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        when(permission.permits(7L, 19L)).thenReturn(true);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        when(permission.permits(7L, 19L)).thenReturn(false);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(source.permits(
                        new ItemRef(8L, 41L, DocumentEvents.DOCUMENT, null),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
    }

    @Test
    void shouldOfferOnlyPrivateDocumentDestinations() {
        var descriptor = new DocumentItemDescriptor();
        assertThat(descriptor.copyCapabilities())
                .containsExactlyInAnyOrder(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    @Test
    void shouldReturnTheGovernedDocumentRecordEvenAfterTheMirrorChanges() {
        readyDocument();
        when(projection.documentById(7L, 19L)).thenReturn(Optional.of(projected("Full body")));
        var pinned = source.pin(item, null);
        var captured = source.capture(pinned, request());
        document.setTitle("New title after capture");
        clearInvocations(documents, projection, activeServers, permission);
        var record = source.record(pinned, captured.files());
        assertThat(record.path("title").asString()).isEqualTo("Document");
        assertThat(record.has("createdAt")).isTrue();
        assertThat(record.path("createdAt").isNull()).isTrue();
        assertThat(record.has("updatedAt")).isTrue();
        assertThat(record.path("updatedAt").isNull()).isTrue();
        assertThat(record)
                .isEqualTo(JsonMapper.builder()
                        .build()
                        .readTree(Objects.requireNonNull(captured.files().get(DocumentContentSource.METADATA_KEY))));
        verifyNoInteractions(documents, projection, activeServers, permission);
        assertThatThrownBy(() -> source.record(pinned, Map.of()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "null", "not json", "{} {}"})
    void shouldRefuseMissingOrMalformedCapturedDocumentRecords(String bytes) {
        readyDocument();
        var pinned = source.pin(item, null);
        assertThatThrownBy(() -> source.record(
                        pinned, Map.of(DocumentContentSource.METADATA_KEY, bytes.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY));
    }

    @Test
    void shouldPreserveActualCapturedDocumentDatesInTheKitRecord() {
        readyDocument();
        Instant created = Instant.parse("2026-01-01T09:00:00Z");
        Instant updated = Instant.parse("2026-10-01T10:00:00Z");
        when(projection.documentById(7L, 19L))
                .thenReturn(Optional.of(new ProjectedDocument(
                        19L, "native-document", "Full body", created, updated, null, null, null, null, null)));
        var pinned = source.pin(item, null);
        var capture = source.capture(pinned, request());
        var record = source.record(pinned, capture.files());
        assertThat(record.path("createdAt").asString()).isEqualTo(created.toString());
        assertThat(record.path("updatedAt").asString()).isEqualTo(updated.toString());
        assertThat(capture.citableTexts())
                .extracting(CitableText::path)
                .contains("context/document.json#/createdAt", "context/document.json#/updatedAt");
    }

    private static ProjectedDocument projected(@Nullable String body) {
        return new ProjectedDocument(19L, "native-document", body, null, null, null, null, null, null, null);
    }

    private static CaptureRequest request() {
        return new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(DocumentContentSource.SOURCE), "3.5.0", 3);
    }
}
