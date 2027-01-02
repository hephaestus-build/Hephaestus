package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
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
        assertThat(pin.provider().value()).isEqualTo("4");
        document.setOutlineRevision(5L);
        assertThat(OutlineDocumentSnapshot.of(document).itemVersion("same")).isNotEqualTo(pin);
        document.setOutlineRevision(4L);
        document.setCollectionId("other");
        var moved = OutlineDocumentSnapshot.of(document).itemVersion("same");
        assertThat(moved).isNotEqualTo(pin);
        assertThat(moved.provider().value()).isEqualTo("4");
    }

    @Test
    void shouldNotInventARevisionFromAnIncompletePin() {
        assertThat(new ItemVersion("outline:4:partial", null).provider().value())
                .isNotEqualTo("4");
        assertThat(new ItemVersion("4", null).provider().value()).isEqualTo("4");
        var document = new OutlineDocument();
        document.setId(5L);
        document.setDocumentId("first");
        document.setCollectionId("selected");
        var pin = OutlineDocumentSnapshot.of(document).itemVersion("same");
        assertThat(pin.provider().value()).isEqualTo(pin.value());
    }
}
