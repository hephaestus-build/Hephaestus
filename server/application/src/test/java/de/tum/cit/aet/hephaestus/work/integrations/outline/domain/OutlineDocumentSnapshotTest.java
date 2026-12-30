package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;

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
        document.setOutlineRevision(5L);
        assertThat(OutlineDocumentSnapshot.of(document).itemVersion("same")).isNotEqualTo(pin);
        document.setOutlineRevision(4L);
        document.setCollectionId("other");
        assertThat(OutlineDocumentSnapshot.of(document).itemVersion("same")).isNotEqualTo(pin);
    }
}
