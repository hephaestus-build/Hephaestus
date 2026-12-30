package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class OutlineDocumentEventRecorderTest extends BaseUnitTest {
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final ConnectionLocks locks = mock(ConnectionLocks.class);
    private final Access grant = OutlineClientFixture.access(
            5L, "team", "https://wiki.example.com", new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));
    private final OutlineDocumentEventRecorder recorder = new OutlineDocumentEventRecorder(items, locks);
    private static final Instant AT = Instant.parse("2026-08-07T09:00:00Z");

    @Test
    void shouldSkipRecordingIfTheGrantExpiredAfterTheMirrorWrite() {
        when(locks.share(5L, ConnectionFencingToken.from(grant.grant()))).thenReturn(false);
        assertThat(recorder.record(
                        grant, snapshot("body-hash"), "documents.update", AT, FoundBy.WEBHOOK, EventSteps.untracked()))
                .isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void shouldReturnTheDurableEventIdentityWhenTheProviderPublishesADocument() {
        when(locks.share(5L, ConnectionFencingToken.from(grant.grant()))).thenReturn(true);
        UUID id = UUID.randomUUID();
        when(items.importRoot(any(), eq(71L)))
                .thenReturn(new ItemRef(5L, 72L, DocumentEvents.DOCUMENT, 11L, null, null, 71L, "OUTLINE"));
        when(items.record(any())).thenReturn(id);
        assertThat(recorder.record(
                        grant, snapshot("body-hash"), "documents.publish", AT, FoundBy.WEBHOOK, EventSteps.untracked()))
                .contains(id);
    }

    @Test
    void shouldRecordNothingWhenTheMirrorHasNoStableContent() {
        assertThat(recorder.record(
                        grant, snapshot(null), "documents.publish", AT, FoundBy.WEBHOOK, EventSteps.untracked()))
                .isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void shouldRecordNothingWhenTheProviderEventDoesNotChangeReviewedContent() {
        assertThat(recorder.record(
                        grant, snapshot("body-hash"), "documents.move", AT, FoundBy.WEBHOOK, EventSteps.untracked()))
                .isEmpty();
        verifyNoInteractions(items);
    }

    private static OutlineDocumentSnapshot snapshot(@Nullable String contentHash) {
        return new OutlineDocumentSnapshot(
                11L,
                "outline-id",
                "collection-id",
                "engineering",
                null,
                "Architecture",
                "architecture",
                null,
                AT,
                contentHash,
                null,
                contentHash == null ? null : 128,
                1L,
                null,
                2L,
                AT);
    }
}
