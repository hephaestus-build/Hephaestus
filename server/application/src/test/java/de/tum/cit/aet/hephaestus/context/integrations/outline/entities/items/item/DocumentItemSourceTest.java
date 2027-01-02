package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DocumentItemSourceTest extends BaseUnitTest {
    private final OutlineDocumentRepository documents = mock(OutlineDocumentRepository.class);
    private final Outline activeServers = mock(Outline.class);
    private final OutlineDocumentPermission permission = mock(OutlineDocumentPermission.class);
    private final ItemRef item = new ItemRef(7L, 41L, DocumentEvents.DOCUMENT, 21L);
    private final OutlineDocument document = new OutlineDocument();
    private final Server connection = OutlineClientFixture.server(
            21L, 7L, true, "https://wiki.example.com", "https://wiki.example.com", "team-a");
    private DocumentItemSource source;

    @BeforeEach
    void setUp() {
        source = new DocumentItemSource(documents, activeServers, permission);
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
        verifyNoInteractions(permission, activeServers);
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
        verifyNoInteractions(activeServers);
    }

    @Test
    void shouldUseTheOwningConnectionWhenTheDocumentIsVisible() {
        readyDocument();
        var pinned = source.pin(item, null);
        assertThat(Objects.requireNonNull(pinned.integration()).providerAccountId())
                .isEqualTo("team-a");
    }

    @Test
    void shouldRejectAnOldVersionWhenTheBodyChanges() {
        readyDocument();
        var pinned = source.pin(item, null);
        document.setContentHash("changed-body-hash");
        assertThatThrownBy(() -> source.pin(item, pinned.version())).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldSayAnItemOwnedByAnotherWorkspaceIsNotVisibleThere() {
        readyDocument();
        var unconnected = new ItemRef(8L, 41L, DocumentEvents.DOCUMENT, null);
        assertThat(source.supports(unconnected)).isTrue();
        assertCode(unconnected, ItemCaptureCode.ITEM_NOT_VISIBLE);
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
        var inactive = new Server(
                connection.connection(),
                false,
                connection.serverUrl(),
                connection.origin(),
                null,
                connection.serverId());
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
}
