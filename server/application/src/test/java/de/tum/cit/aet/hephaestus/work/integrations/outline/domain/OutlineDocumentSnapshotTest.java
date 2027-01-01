package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineDocumentSnapshotTest {
    @Test
    void shouldInvalidateAnIdenticalPassageWhenTheRevisionOrSelectionChanges() {
        var document = new OutlineDocument();
        document.setId(5L);
        document.setDocumentId("first");
        document.setCollectionId("selected");
        document.setOutlineUpdatedAt(Instant.EPOCH);
        document.setOutlineRevision(4L);
        var pin = OutlineDocumentSnapshot.of(document).itemVersion("same");
        var descriptor = new DocumentItemDescriptor();
        assertThat(descriptor.readRevision(pin.value())).isEqualTo("4");
        document.setOutlineRevision(5L);
        assertThat(OutlineDocumentSnapshot.of(document).itemVersion("same")).isNotEqualTo(pin);
        document.setOutlineRevision(4L);
        document.setCollectionId("other");
        var moved = OutlineDocumentSnapshot.of(document).itemVersion("same");
        assertThat(moved).isNotEqualTo(pin);
        assertThat(descriptor.readRevision(moved.value())).isEqualTo("4");
    }

    @Test
    void shouldNotInventARevisionFromAnIncompletePin() {
        var descriptor = new DocumentItemDescriptor();
        assertThat(descriptor.readRevision("outline:4:partial")).isNotEqualTo("4");
        assertThat(descriptor.readRevision("4")).isEqualTo("4");
        var document = new OutlineDocument();
        document.setId(5L);
        document.setDocumentId("first");
        document.setCollectionId("selected");
        var pin = OutlineDocumentSnapshot.of(document).itemVersion("same");
        assertThat(descriptor.readRevision(pin.value())).isEqualTo(pin.value());
    }
}
