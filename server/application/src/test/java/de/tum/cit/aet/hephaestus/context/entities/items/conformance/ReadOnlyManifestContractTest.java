package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Reading an item does not make the provider a writer for feedback on that item. */
abstract class ReadOnlyManifestContractTest extends ItemReadContractTest {
    @Test
    void shouldDeliverNoCopyEvenWhenTheItemSupportsConversation() {
        assertThat(manifest().reviewContribution().delivers()).isEmpty();
    }
}
