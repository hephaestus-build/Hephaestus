package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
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
        var expiry = new ArtifactExpiry(records, objects, _ -> cleanup, fence);
        var address = new ArtifactRecords.Address(4, UUID.randomUUID());
        when(fence.erase()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(records.due()).thenReturn(List.of(address));
        doThrow(new IllegalStateException()).doNothing().when(objects).erase(4, address.id());

        assertThatThrownBy(expiry::sweep).isInstanceOf(IllegalStateException.class);
        verify(records, never()).removed(address);
        verify(cleanup).failed(0);
        expiry.sweep();
        verify(records).removed(address);
        verify(cleanup).ended(1, true);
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
