package de.tum.cit.aet.hephaestus.work.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.connections.connection.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.provider.PayloadParsingException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentSyncScheduler;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

/**
 * The consumer-side handler resolves the body's subscription id to its workspace and routes on the
 * body's event name: {@code documents.*} with a payload id → targeted document refresh, without one →
 * whole-workspace reconcile fallback; {@code collections.*} → catalog refresh; anything else is
 * acknowledged without work. A delivery whose subscription no longer resolves (disconnected between
 * publish and consume) is a no-op rather than a NAK loop. Every {@code documents.*} delivery also
 * appends one row to the per-document event log — best-effort, so a log failure never blocks routing.
 */
class OutlineWebhookMessageHandlerTest extends BaseUnitTest {

    private static final String ROUTE = "key/route";

    @Mock
    private OutlineAccess access;

    @Mock
    private ConnectionSources sources;

    @Mock
    private OutlineDocumentSyncScheduler syncScheduler;

    private OutlineWebhookMessageHandler handler() {
        return new OutlineWebhookMessageHandler(
                sources,
                access,
                syncScheduler,
                JsonMapper.builder().build(),
                new OutlineOriginPolicy(Set.of("https://wiki.example.com")));
    }

    private static ProviderEvent message(String subscriptionId, String event, @Nullable String payloadId) {
        return message(subscriptionId, event, payloadId, null, null);
    }

    private static ProviderEvent message(
            String subscriptionId,
            String event,
            @Nullable String payloadId,
            @Nullable String actorId,
            @Nullable String createdAt) {
        ProviderEvent msg = routedMessage(ROUTE);
        String payload = payloadId == null ? "{}" : "{\"id\":\"" + payloadId + "\"}";
        StringBuilder body = new StringBuilder("{\"webhookSubscriptionId\":\"")
                .append(subscriptionId)
                .append("\",\"event\":\"")
                .append(event)
                .append("\"");
        if (actorId != null) {
            body.append(",\"actorId\":\"").append(actorId).append("\"");
        }
        if (createdAt != null) {
            body.append(",\"createdAt\":\"").append(createdAt).append("\"");
        }
        body.append(",\"payload\":").append(payload).append("}");
        when(msg.payload()).thenReturn(body.toString().getBytes(StandardCharsets.UTF_8));
        return msg;
    }

    /** A message the receiver published from a delivery verified on {@code route}. */
    private static ProviderEvent routedMessage(String route) {
        ProviderEvent msg = mock(ProviderEvent.class);
        lenient().when(msg.header(ProviderEvent.OUTLINE_ROUTE)).thenReturn(route);
        return msg;
    }

    private static final Grant GRANT = new Grant(
            42L, "team-1", "https://wiki.example.com", new ConnectionGrant(71L, IntegrationKind.OUTLINE, 2L, 4L));

    private void resolves(String subscriptionId, long workspaceId) {
        var install = Optional.of(new OutlineAccess.Install(GRANT, Optional::empty));
        when(access.find(new IntegrationRef(IntegrationKind.OUTLINE, workspaceId, null)))
                .thenReturn(install);
        when(access.current(GRANT)).thenReturn(install);
        when(sources.findOutlineSubscription(subscriptionId, ROUTE))
                .thenReturn(Optional.of(
                        new OutlineSource(1L, workspaceId, true, "https://wiki.example.com", null, null, true)));
    }

    @Test
    void aDeliveryOnAnotherRouteIsNotPersistedOrRefreshed() {
        when(sources.findOutlineSubscription("sub-1", ROUTE)).thenReturn(Optional.empty());

        handler().onMessage(message("sub-1", "documents.update", "doc-9"));

        verifyNoInteractions(syncScheduler);
    }

    @Test
    void shouldDropAnEarlierDeletionEvenWhenTheSubscriptionStillResolvesToOneWorkspace() {
        when(sources.findOutlineSubscription("sub-1", ROUTE))
                .thenReturn(
                        Optional.of(new OutlineSource(1L, 42L, true, "https://wiki.example.com", null, null, true)));
        var workspace = new IntegrationRef(IntegrationKind.OUTLINE, 42L, null);
        when(access.find(workspace)).thenReturn(Optional.empty());
        var deletion = message("sub-1", "documents.delete", "doc-9");

        handler().onMessage(deletion);

        verify(access).find(workspace);
        verifyNoInteractions(syncScheduler);
    }

    @Test
    void shouldDiscardADeletionWhenTheWorkspaceNowPointsToAnotherOrigin() {
        when(sources.findOutlineSubscription("sub-1", ROUTE))
                .thenReturn(
                        Optional.of(new OutlineSource(1L, 42L, true, "https://wiki.example.com", null, null, true)));
        when(access.find(new IntegrationRef(IntegrationKind.OUTLINE, 42L, null)))
                .thenReturn(Optional.of(new OutlineAccess.Install(
                        new Grant(42L, "team-1", "https://other.example.com", GRANT.connection()), Optional::empty)));

        handler().onMessage(message("sub-1", "documents.delete", "doc-9"));

        verifyNoInteractions(syncScheduler);
    }

    @Test
    void removedOriginIsNotPersistedOrRefreshed() {
        when(sources.findOutlineSubscription("sub-1", ROUTE))
                .thenReturn(
                        Optional.of(new OutlineSource(1L, 42L, true, "https://removed.example.com", null, null, true)));

        handler().onMessage(message("sub-1", "documents.update", "doc-9"));

        verifyNoInteractions(syncScheduler);
    }

    @Test
    void documentEventWithPayloadId_refreshesThatDocument() {
        resolves("sub-1", 42L);
        OutlineWebhookMessageHandler handler = handler();
        // The handler registers under the single collapsed document key the parser folds every event onto.
        assertThat(handler.key()).isEqualTo(OutlineEventType.KEY);

        handler.onMessage(message("sub-1", "documents.update", "doc-9"));

        verify(syncScheduler).refreshDocumentNow(GRANT, "documents.update", "doc-9", null);
        verify(syncScheduler, never()).syncWorkspaceNow(any());
    }

    @Test
    void documentDeleteEvent_routesTheEventNameThrough() {
        resolves("sub-1", 42L);

        handler().onMessage(message("sub-1", "documents.delete", "doc-9"));

        verify(syncScheduler).refreshDocumentNow(GRANT, "documents.delete", "doc-9", null);
    }

    @Test
    void documentEventWithoutPayloadId_fallsBackToWorkspaceReconcile() {
        resolves("sub-1", 42L);

        handler().onMessage(message("sub-1", "documents.update", null));

        verify(syncScheduler).syncWorkspaceNow(GRANT);
        verify(syncScheduler, never()).refreshDocumentNow(any(), anyString(), anyString(), any());
        // No document id → nothing to attribute an event row to.
    }

    @Test
    void collectionEvent_refreshesTheCatalog() {
        resolves("sub-1", 42L);

        handler().onMessage(message("sub-1", "collections.delete", "col-3"));

        verify(syncScheduler).refreshCollectionCatalogNow(GRANT, "collections.delete", "col-3");
        // The event log is a documents.* trail only.
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.update", "collections.delete"})
    void shouldLeaveTheDeliveryForARetryWhenTheConnectionChangesWhileItIsHandled(String event) {
        resolves("sub-1", 42L);
        when(access.current(GRANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler().onMessage(message("sub-1", event, "id-1")))
                .isInstanceOf(ConnectionModeConflictException.class);
    }

    @Test
    void collectionEventWithoutPayloadId_passesNull() {
        resolves("sub-1", 42L);

        handler().onMessage(message("sub-1", "collections.update", null));

        verify(syncScheduler).refreshCollectionCatalogNow(GRANT, "collections.update", null);
    }

    @Test
    void unknownEvent_isAcknowledgedWithoutWork() {
        resolves("sub-1", 42L);

        handler().onMessage(message("sub-1", "webhookSubscriptions.update", "x"));

        verifyNoInteractions(syncScheduler);
    }

    @Test
    void unresolvableSubscription_isNoOp() {
        when(sources.findOutlineSubscription("gone", ROUTE)).thenReturn(Optional.empty());

        handler().onMessage(message("gone", "documents.update", "doc-9"));

        verifyNoInteractions(syncScheduler);
    }

    static Stream<byte[]> malformedBodies() {
        return Stream.of("not json at all {{{".getBytes(StandardCharsets.UTF_8), new byte[0], (byte[]) null);
    }

    @ParameterizedTest(name = "malformed body [{index}] becomes a replayable parsing failure")
    @MethodSource("malformedBodies")
    void shouldRejectMalformedBodyForDurableCapture(byte[] body) {
        ProviderEvent msg = routedMessage(ROUTE);
        when(msg.payload()).thenReturn(body);

        assertThatThrownBy(() -> handler().onMessage(msg)).isInstanceOf(PayloadParsingException.class);

        verifyNoInteractions(syncScheduler);
    }

    @Test
    void documentEventWithNonObjectModel_fallsBackToNullWithoutCrashing() {
        // payload.model is a JSON string, not the expected object — parseModel's field lookups on a
        // scalar node must degrade to "no usable model", not throw.
        resolves("sub-1", 42L);
        ProviderEvent msg = routedMessage(ROUTE);
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":\"not-an-object\"}}";
        when(msg.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));

        handler().onMessage(msg);

        verify(syncScheduler).refreshDocumentNow(GRANT, "documents.update", "doc-9", null);
    }

    @Test
    void documentEventWithUsableModel_passesItThrough() {
        resolves("sub-1", 42L);
        ProviderEvent msg = routedMessage(ROUTE);
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"id\":\"doc-9\",\"collectionId\":\"col-1\","
                + "\"title\":\"Doc\",\"url\":\"/doc/doc-9\"}}}";
        when(msg.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));

        handler().onMessage(msg);

        ArgumentCaptor<OutlineDocumentModel> model = ArgumentCaptor.forClass(OutlineDocumentModel.class);
        verify(syncScheduler).refreshDocumentNow(eq(GRANT), eq("documents.update"), eq("doc-9"), model.capture());
        assertThat(model.getValue()).isNotNull();
        assertThat(model.getValue().getId()).isEqualTo("doc-9");
        assertThat(model.getValue().getCollectionId()).isEqualTo("col-1");
        assertThat(model.getValue().getTitle()).isEqualTo("Doc");
    }

    @Test
    void documentEventWithModelMissingCollectionId_fallsBackToNull() {
        resolves("sub-1", 42L);
        ProviderEvent msg = routedMessage(ROUTE);
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"id\":\"doc-9\",\"title\":\"Doc\"}}}";
        when(msg.payload()).thenReturn(body.getBytes(StandardCharsets.UTF_8));

        handler().onMessage(msg);

        verify(syncScheduler).refreshDocumentNow(GRANT, "documents.update", "doc-9", null);
    }
}
