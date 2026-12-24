package de.tum.cit.aet.hephaestus.work.outline.webhook;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletion;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeliveries;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentSyncScheduler;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineMirrorRetentionService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

/**
 * The consumer-side handler asks Connections which connection takes the delivery and routes on the
 * body's event name: {@code documents.*} with a payload id → targeted document refresh, without one →
 * whole-workspace reconcile fallback; {@code collections.*} → catalog refresh; anything else is
 * acknowledged without work. A delivery that no connection takes (disconnected between
 * publish and consume) is a no-op rather than a NAK loop. Every {@code documents.*} delivery also
 * appends one row to the per-document event log — best-effort, so a log failure never blocks routing.
 */
class OutlineWebhookEventHandlerTest extends BaseUnitTest {

    private static final String ROUTE = "key/route";

    @Mock
    private OutlineAccess access;

    @Mock
    private OutlineDeliveries deliveries;

    @Mock
    private OutlineDocumentSyncScheduler syncScheduler;

    @Mock
    private OutlineMirrorRetentionService retention;

    private OutlineWebhookEventHandler handler() {
        return new OutlineWebhookEventHandler(
                access,
                deliveries,
                syncScheduler,
                retention,
                JsonMapper.builder().build());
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
        return routed(body.toString());
    }

    /** The event of a delivery that the receiver verified on {@link #ROUTE}. */
    private static ProviderEvent routed(String body) {
        return ProviderEvents.event(
                "outline.sub-1.event", body.getBytes(StandardCharsets.UTF_8), Map.of(ProviderEvent.ROUTE, ROUTE));
    }

    private static final Grant GRANT = new Grant(
            42L,
            "team-1",
            "https://wiki.example.com",
            new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 4L));

    private void admits(String subscriptionId) {
        when(deliveries.forDelivery(subscriptionId, ROUTE)).thenReturn(Optional.of(GRANT));
    }

    @Test
    void documentEventWithPayloadId_refreshesThatDocument() {
        admits("sub-1");
        OutlineWebhookEventHandler handler = handler();
        // The handler registers under the single collapsed document key the parser folds every event onto.
        assertThat(handler.key()).isEqualTo(OutlineEventType.KEY);

        handle(handler, message("sub-1", "documents.update", "doc-9"));

        verify(syncScheduler).refreshDocumentNow(eq(GRANT), eq("documents.update"), eq("doc-9"), eq(null), any());
        verify(syncScheduler, never()).syncWorkspaceNow(any(), any());
    }

    @Test
    void shouldReadTheDocumentWhenItsDeletionHasNoTime() {
        admits("sub-1");

        handle(handler(), message("sub-1", "documents.delete", "doc-9"));

        verify(syncScheduler).refreshDocumentNow(eq(GRANT), eq("documents.delete"), eq("doc-9"), eq(null), any());
        verifyNoInteractions(retention);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.permanent_delete"})
    void shouldApplyADatedDeletionWithoutAGrant(String event) {
        when(deliveries.forDeletion("sub-1", ROUTE)).thenReturn(Optional.of(GRANT.ref()));
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"" + event + "\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"updatedAt\":\"2026-12-23T12:00:00.123Z\"}}}";

        handle(handler(), routed(body));

        verify(retention)
                .applyDeletion(
                        eq(GRANT.ref()),
                        eq(new OutlineDeletion(
                                OutlineEventType.DOCUMENT, "doc-9", Instant.parse("2026-12-23T12:00:00.123Z"))),
                        any());
        verify(deliveries, never()).forDelivery(any(), any());
        verifyNoInteractions(syncScheduler);
    }

    @Test
    void documentEventWithoutPayloadId_fallsBackToWorkspaceReconcile() {
        admits("sub-1");

        handle(handler(), message("sub-1", "documents.update", null));

        verify(syncScheduler).syncWorkspaceNow(eq(GRANT), any());
        verify(syncScheduler, never()).refreshDocumentNow(any(), anyString(), anyString(), any(), any());
        // No document id → nothing to attribute an event row to.
    }

    @Test
    void shouldGiveTheEventBackToTheInboxWhenOutlineLimitsTheReconcile() {
        when(deliveries.forDelivery("sub-1", ROUTE)).thenReturn(Optional.of(GRANT));
        var limited = new ThrottleException(Instant.now().plusSeconds(600));
        doThrow(limited).when(syncScheduler).syncWorkspaceNow(eq(GRANT), any());

        assertThatThrownBy(() -> handle(handler(), message("sub-1", "documents.update", null)))
                .isSameAs(limited);
    }

    @Test
    void shouldApplyTheDeletionOfACollectionAtTheTimeOfItsDelivery() {
        when(deliveries.forDeletion("sub-1", ROUTE)).thenReturn(Optional.of(GRANT.ref()));

        handle(handler(), message("sub-1", "collections.delete", "col-3", null, "2026-12-23T12:00:00Z"));

        verify(retention)
                .applyDeletion(
                        eq(GRANT.ref()),
                        eq(new OutlineDeletion(
                                OutlineEventType.COLLECTION, "col-3", Instant.parse("2026-12-23T12:00:00Z"))),
                        any());
        verifyNoInteractions(syncScheduler);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.update", "collections.update"})
    void shouldLeaveTheDeliveryForARetryWhenTheConnectionChangesWhileItIsHandled(String event) {
        admits("sub-1");
        doThrow(new ConnectionEndedException(GRANT.workspaceId())).when(access).requireCurrent(GRANT);

        assertThatThrownBy(() -> handle(handler(), message("sub-1", event, "id-1")))
                .isInstanceOf(ConnectionEndedException.class);
    }

    @Test
    void shouldRefreshTheCatalogForAnotherEventOfACollection() {
        admits("sub-1");

        handle(handler(), message("sub-1", "collections.update", null));

        verify(syncScheduler).refreshCollectionCatalogNow(eq(GRANT), any());
    }

    @Test
    void unknownEvent_isAcknowledgedWithoutWork() {
        admits("sub-1");

        handle(handler(), message("sub-1", "webhookSubscriptions.update", "x"));

        verifyNoInteractions(syncScheduler);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.update", "documents.delete", "collections.delete"})
    void shouldDoNothingWhenConnectionsDoesNotAdmitTheDelivery(String event) {
        lenient().when(deliveries.forDelivery("gone", ROUTE)).thenReturn(Optional.empty());
        lenient().when(deliveries.forDeletion("gone", ROUTE)).thenReturn(Optional.empty());

        handle(handler(), message("gone", event, "id-1"));

        verifyNoInteractions(syncScheduler, retention);
    }

    @Test
    void documentEventWithNonObjectModel_fallsBackToNullWithoutCrashing() {
        // payload.model is a JSON string, not the expected object — parseModel's field lookups on a
        // scalar node must degrade to "no usable model", not throw.
        admits("sub-1");
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":\"not-an-object\"}}";

        handle(handler(), routed(body));

        verify(syncScheduler).refreshDocumentNow(eq(GRANT), eq("documents.update"), eq("doc-9"), eq(null), any());
    }

    @Test
    void documentEventWithUsableModel_passesItThrough() {
        admits("sub-1");
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"id\":\"doc-9\",\"collectionId\":\"col-1\","
                + "\"title\":\"Doc\",\"url\":\"/doc/doc-9\"}}}";

        handle(handler(), routed(body));

        ArgumentCaptor<OutlineDocumentModel> model = ArgumentCaptor.forClass(OutlineDocumentModel.class);
        verify(syncScheduler)
                .refreshDocumentNow(eq(GRANT), eq("documents.update"), eq("doc-9"), model.capture(), any());
        assertThat(model.getValue()).isNotNull();
        assertThat(model.getValue().getId()).isEqualTo("doc-9");
        assertThat(model.getValue().getCollectionId()).isEqualTo("col-1");
        assertThat(model.getValue().getTitle()).isEqualTo("Doc");
    }

    @Test
    void documentEventWithModelMissingCollectionId_fallsBackToNull() {
        admits("sub-1");
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"id\":\"doc-9\",\"title\":\"Doc\"}}}";

        handle(handler(), routed(body));

        verify(syncScheduler).refreshDocumentNow(eq(GRANT), eq("documents.update"), eq("doc-9"), eq(null), any());
    }
}
