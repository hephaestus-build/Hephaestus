package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CommonPrefix;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
import software.amazon.awssdk.services.s3.paginators.ListObjectVersionsIterable;

@Tag("unit")
class ArtifactExpiryTest {
    @Test
    void shouldLeaveADeletionPendingWhenObjectStorageFails() {
        var records = mock(ArtifactRecords.class);
        var objects = mock(EvidenceObjects.class);
        var fence = mock(PersonDataCopyFence.class);
        var cleanup = mock(CleanupRuns.Cleanup.class);
        var spaces = mock(Workspaces.class);
        var expiry = new ArtifactExpiry(
                records,
                objects,
                _ -> cleanup,
                fence,
                spaces,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                new Retention(24, 90));
        var address = new ArtifactRecords.Address(4, UUID.randomUUID());
        when(fence.erase()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(spaces.allIds()).thenReturn(List.of(3L));
        when(objects.captureWorkspaces()).thenReturn(Set.of(4L));
        when(records.due(4, 20)).thenReturn(List.of(address));
        doThrow(new IllegalStateException()).doNothing().when(objects).erase(4, address.id());

        assertThatThrownBy(expiry::sweep).isInstanceOf(IllegalStateException.class);
        verify(records).releaseAbandonedCases(3, 20);
        verify(records).releaseSupersededChanges(3, 20);
        verify(records).releaseEndedTraces(3, Instant.EPOCH.minusSeconds(90 * 86_400L), 500);
        verify(records).due(3, 20);
        verify(records, never()).removed(address);
        verify(cleanup).failed(0);
        expiry.sweep();
        verify(records).removed(address);
        verify(cleanup).ended(1, true);
    }

    @Test
    void shouldDeleteEverythingThatIsDueAndTakeTurnsBetweenWorkspaces() {
        var records = mock(ArtifactRecords.class);
        var objects = mock(EvidenceObjects.class);
        var fence = mock(PersonDataCopyFence.class);
        var cleanup = mock(CleanupRuns.Cleanup.class);
        var spaces = mock(Workspaces.class);
        var expiry = new ArtifactExpiry(
                records, objects, _ -> cleanup, fence, spaces, Clock.systemUTC(), new Retention(24, 90));
        var broken = new ArtifactRecords.Address(1, UUID.randomUUID());
        var erased = new ArtifactRecords.Address(3, UUID.randomUUID());
        when(fence.erase()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(spaces.allIds()).thenReturn(List.of(2L, 3L));
        when(records.due(2, 20))
                .thenReturn(addresses(20))
                .thenReturn(addresses(20))
                .thenReturn(addresses(5));
        when(records.due(3, 20)).thenReturn(List.of(erased));

        expiry.sweep();
        verify(cleanup).ended(46, true);
        var order = inOrder(records);
        order.verify(records).due(2, 20);
        order.verify(records).removed(erased);
        order.verify(records, times(2)).due(2, 20);

        when(spaces.allIds()).thenReturn(List.of(1L, 3L));
        when(records.due(1, 20)).thenReturn(List.of(broken));
        doThrow(new IllegalStateException()).when(objects).erase(1, broken.id());
        assertThatThrownBy(expiry::sweep).isInstanceOf(IllegalStateException.class);
        verify(records, times(2)).removed(erased);
        verify(cleanup).failed(1);
    }

    private static List<ArtifactRecords.Address> addresses(int count) {
        return Stream.generate(() -> new ArtifactRecords.Address(2, UUID.randomUUID()))
                .limit(count)
                .toList();
    }

    @Test
    void shouldRecoverTheWorkspaceOfAnOrphanedCaptureWithoutListingItsContents() {
        var client = mock(S3Client.class);
        var request = ListObjectVersionsRequest.builder()
                .bucket("evidence")
                .prefix("captures/")
                .delimiter("/")
                .build();
        var versions = ListObjectVersionsResponse.builder()
                .commonPrefixes(
                        CommonPrefix.builder().prefix("captures/4/").build(),
                        CommonPrefix.builder().prefix("captures/0/").build(),
                        CommonPrefix.builder()
                                .prefix("captures/9999999999999999999/")
                                .build(),
                        CommonPrefix.builder().prefix("captures/42/extra/").build(),
                        CommonPrefix.builder().prefix("other/9/").build())
                .isTruncated(false)
                .build();
        when(client.listObjectVersionsPaginator(request)).thenReturn(new ListObjectVersionsIterable(client, request));
        when(client.listObjectVersions(any(ListObjectVersionsRequest.class))).thenReturn(versions);
        try (var objects = new S3EvidenceObjects(client, "evidence")) {
            assertThat(objects.captureWorkspaces()).containsExactly(4L);
        }
    }

    @Test
    void shouldRemoveOnlyTheExactVersionsWhenThePutResponseWasLost() {
        UUID id = UUID.randomUUID();
        String key = "captures/4/" + id;
        var client = mock(S3Client.class);
        var request = ListObjectVersionsRequest.builder()
                .bucket("evidence")
                .prefix(key)
                .build();
        var versions = ListObjectVersionsResponse.builder()
                .versions(
                        ObjectVersion.builder().key(key).versionId("old").build(),
                        ObjectVersion.builder().key(key).versionId("new").build(),
                        ObjectVersion.builder()
                                .key(key + "x")
                                .versionId("other")
                                .build())
                .isTruncated(false)
                .build();
        when(client.listObjectVersionsPaginator(request)).thenReturn(new ListObjectVersionsIterable(client, request));
        when(client.listObjectVersions(any(ListObjectVersionsRequest.class))).thenReturn(versions);
        try (var objects = new S3EvidenceObjects(client, "evidence")) {
            assertThatThrownBy(() -> objects.recover(4, id)).isInstanceOf(IllegalStateException.class);
            objects.erase(4, id);
        }
        for (String version : List.of("old", "new")) {
            verify(client)
                    .deleteObject(DeleteObjectRequest.builder()
                            .bucket("evidence")
                            .key(key)
                            .versionId(version)
                            .build());
        }
        verify(client, never())
                .deleteObject(DeleteObjectRequest.builder()
                        .bucket("evidence")
                        .key(key + "x")
                        .versionId("other")
                        .build());
    }
}
