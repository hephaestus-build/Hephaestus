package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.PartReads;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionReadersTest {
    @Test
    void requiresTheSameProjectionForEveryReaderAndRepeatsTheCheckAtDelivery() {
        var destination = new Address("thread", "1", "messages", Optional.empty(), Optional.empty());
        var target = new Address("document", "2", "body", Optional.empty(), Optional.of("v1"));
        PartReads<?> origin = mock(PartReads.class);
        var readers = mock(ItemReaders.class);
        PartReads<?> one = mock(PartReads.class);
        PartReads<?> two = mock(PartReads.class);
        when(origin.workspaceId()).thenReturn(1L);
        when(origin.connectionId()).thenReturn(2L);
        when(readers.bind(1, 3, 5, ItemReaders.Purpose.VIEW)).thenReturn(one);
        when(readers.bind(1, 3, 6, ItemReaders.Purpose.VIEW)).thenReturn(two);
        when(one.visibility(target)).thenReturn(Optional.of("full"));
        when(two.visibility(target))
                .thenReturn(Optional.of("full"))
                .thenReturn(Optional.of("redacted"))
                .thenReturn(Optional.empty());
        var audience = ConnectionReaders.sharing(origin, destination, readers);
        assertThat(audience.covers(3, target, "full", true, true)).isFalse();
        when(origin.audience(destination)).thenReturn(Optional.of(Set.of(5L, 6L)));
        assertThat(audience.covers(3, target, "full", false, false)).isFalse();
        assertThat(audience.covers(3, target, "full", false, true)).isTrue();
        assertThat(audience.covers(3, target, "full", false, true)).isFalse();
        assertThat(audience.covers(3, target, "full", false, true)).isFalse();
        when(origin.visibility(destination)).thenReturn(Optional.of("workspace"));
        assertThat(audience.covers(3, target, "full", true, false)).isTrue();
        assertThat(audience.covers(3, target, "full", false, false)).isFalse();
    }
}
