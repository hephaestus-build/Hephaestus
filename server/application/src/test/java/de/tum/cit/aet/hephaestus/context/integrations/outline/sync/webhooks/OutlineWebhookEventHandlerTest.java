package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks;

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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentNotice;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineDeliveryFixture;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

/**
 * The adapter checks the connection and route. Work acts on the
 * body's event name: {@code documents.*} with a payload id → targeted document refresh, without one →
 * whole-workspace reconcile fallback; {@code collections.*} → catalog refresh; anything else is
 * acknowledged without work. A delivery that no connection takes (disconnected between
 * publish and consume) is a no-op rather than a NAK loop. Every {@code documents.*} delivery also
 * appends one row to the per-document event log — best-effort, so a log failure never blocks routing.
 */
class OutlineWebhookEventHandlerTest extends BaseUnitTest {

    private static final String ROUTE = "key/route";

    private static final OutlineDocumentNotice UNDATED = new OutlineDocumentNotice(null, null, null);

    @Mock
    private OutlineConnectionResolver deliveries;

    @Mock
    private OutlineDocumentSyncService syncService;

    @Mock
    private OutlineMirrorRetentionService retention;

    private OutlineWebhookEventHandler handler() {
        return OutlineHandlers.refresh(
                new OutlineDeliveryFixture(deliveries, GRANT.workspaceId()).access(), syncService, retention);
    }

    private static String message(String subscriptionId, String event, @Nullable String payloadId) {
        return message(subscriptionId, event, payloadId, null, null);
    }

    private static String message(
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
        return body.toString();
    }

    private void deliver(OutlineWebhookEventHandler handler, String body) {
        new OutlineDeliveryFixture(deliveries, GRANT.workspaceId())
                .handle(handler, "outline.sub-1.event", body.getBytes(StandardCharsets.UTF_8), ROUTE);
    }

    private static final Access GRANT = OutlineClientFixture.access(
            42L,
            "team-1",
            "https://wiki.example.com",
            new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 4L));

    private void admits(String subscriptionId) {
        when(deliveries.forDelivery(subscriptionId, ROUTE)).thenReturn(Optional.of(GRANT));
        when(deliveries.isCurrent(GRANT)).thenReturn(true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"comments.create", "comments.update", "comments.delete"})
    void refreshesOnlyTheDocumentThatOwnsTheComment(String event) {
        admits("sub-1");
        deliver(handler(), """
            {"webhookSubscriptionId":"sub-1","event":"%s",
             "payload":{"id":"comment","model":{"documentId":"doc-9"}}}
            """.formatted(event));
        verify(syncService).refreshComments(eq(GRANT), eq("doc-9"), any());
        verify(syncService, never()).syncWorkspace(any(), any());
    }

    @Test
    void documentEventWithPayloadId_refreshesThatDocument() {
        admits("sub-1");
        OutlineWebhookEventHandler handler = handler();
        // The handler registers under the single collapsed document key the parser folds every event onto.
        assertThat(new EventTypeKey(
                        IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName()))
                .isEqualTo(new EventTypeKey(IntegrationKind.OUTLINE, "document"));

        deliver(handler, message("sub-1", "documents.update", "doc-9"));

        verify(syncService).refreshDocument(eq(GRANT), eq("documents.update"), eq("doc-9"), eq(UNDATED), any());
        verify(syncService, never()).syncWorkspace(any(), any());
    }

    @Test
    void shouldReadTheDocumentWhenItsDeletionHasNoTime() {
        admits("sub-1");

        deliver(handler(), message("sub-1", "documents.delete", "doc-9"));

        verify(syncService).refreshDocument(eq(GRANT), eq("documents.delete"), eq("doc-9"), eq(UNDATED), any());
        verifyNoInteractions(retention);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.permanent_delete"})
    void shouldApplyADatedDeletionWithoutAGrant(String event) {
        when(deliveries.forDeletion("sub-1", ROUTE))
                .thenReturn(Optional.of(GRANT.grant().connection()));
        String body = "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"" + event + "\","
                + "\"payload\":{\"id\":\"doc-9\",\"model\":{\"updatedAt\":\"2026-12-23T12:00:00.123Z\","
                + "\"deletedAt\":\"2026-12-23T12:00:00.100Z\"}}}";

        deliver(handler(), body);

        verify(retention)
                .applyDeletion(
                        eq(new Removal(
                                GRANT.grant().connection(),
                                Resource.DOCUMENT,
                                "doc-9",
                                Instant.parse("2026-12-23T12:00:00.123Z"))),
                        any());
        verify(deliveries, never()).forDelivery(any(), any());
        verifyNoInteractions(syncService);
    }

    @Test
    void documentEventWithoutPayloadId_fallsBackToWorkspaceReconcile() {
        admits("sub-1");

        deliver(handler(), message("sub-1", "documents.update", null));

        verify(syncService).syncWorkspace(eq(GRANT), any());
        verify(syncService, never()).refreshDocument(any(), anyString(), anyString(), any(), any());
        // No document id → nothing to attribute an event row to.
    }

    @Test
    void shouldGiveTheEventBackToTheInboxWhenOutlineLimitsTheReconcile() {
        when(deliveries.forDelivery("sub-1", ROUTE)).thenReturn(Optional.of(GRANT));
        var limited = new ThrottleException(Instant.now().plusSeconds(600));
        doThrow(limited).when(syncService).syncWorkspace(eq(GRANT), any());

        assertThatThrownBy(() -> deliver(handler(), message("sub-1", "documents.update", null)))
                .isSameAs(limited);
    }

    @Test
    void shouldApplyTheDeletionOfACollectionAtTheTimeOfItsDelivery() {
        when(deliveries.forDeletion("sub-1", ROUTE))
                .thenReturn(Optional.of(GRANT.grant().connection()));

        deliver(handler(), message("sub-1", "collections.delete", "col-3", null, "2026-12-23T12:00:00Z"));

        verify(retention)
                .applyDeletion(
                        eq(new Removal(
                                GRANT.grant().connection(),
                                Resource.COLLECTION,
                                "col-3",
                                Instant.parse("2026-12-23T12:00:00Z"))),
                        any());
        verifyNoInteractions(syncService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.update", "collections.update"})
    void shouldLeaveTheDeliveryForARetryWhenTheConnectionChangesWhileItIsHandled(String event) {
        admits("sub-1");
        when(deliveries.isCurrent(GRANT)).thenReturn(false);

        assertThatThrownBy(() -> deliver(handler(), message("sub-1", event, "id-1")))
                .isInstanceOf(ConnectionEndedException.class);
    }

    @Test
    void shouldRefreshTheCatalogForAnotherEventOfACollection() {
        admits("sub-1");

        deliver(handler(), message("sub-1", "collections.update", null));

        verify(syncService).refreshCollectionCatalog(eq(GRANT), any());
    }

    @Test
    void unknownEvent_isAcknowledgedWithoutWork() {
        admits("sub-1");

        deliver(handler(), message("sub-1", "webhookSubscriptions.update", "x"));

        verifyNoInteractions(syncService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.update", "documents.delete", "collections.delete"})
    void shouldDoNothingWhenConnectionsDoesNotAdmitTheDelivery(String event) {
        lenient().when(deliveries.forDelivery("gone", ROUTE)).thenReturn(Optional.empty());
        lenient().when(deliveries.forDeletion("gone", ROUTE)).thenReturn(Optional.empty());

        deliver(handler(), message("gone", event, "id-1"));

        verifyNoInteractions(syncService, retention);
    }

    @Test
    void shouldPassOnWhereTheDocumentIsAndWhenItChanged() {
        admits("sub-1");

        deliver(handler(), """
                {"webhookSubscriptionId":"sub-1","event":"documents.archive","payload":{"id":"doc-9",
                 "model":{"collectionId":"col-1","updatedAt":"2026-01-02T00:00:00.123Z",
                 "archivedAt":"2026-01-02T00:00:00Z"}}}""");

        verify(syncService)
                .refreshDocument(
                        eq(GRANT),
                        eq("documents.archive"),
                        eq("doc-9"),
                        eq(new OutlineDocumentNotice(
                                "col-1",
                                Instant.parse("2026-01-02T00:00:00.123Z"),
                                Instant.parse("2026-01-02T00:00:00Z"))),
                        any());
    }

    /** The sync then asks Outline for the current state. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"updatedAt\":\"2026-01-02T00:00:00Z\"",
                "\"model\":{\"updatedAt\":\"yesterday\"}",
                "\"model\":{\"updatedAt\":7}"
            })
    void shouldRefreshTheDocumentWithoutADateWhenTheDeliveryHasNoneThatCanBeRead(String field) {
        admits("sub-1");

        deliver(
                handler(),
                "{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\",\"payload\":{\"id\":\"doc-9\","
                        + field + "}}");

        verify(syncService).refreshDocument(eq(GRANT), eq("documents.update"), eq("doc-9"), eq(UNDATED), any());
    }
}
