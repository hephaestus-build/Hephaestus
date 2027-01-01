package de.tum.cit.aet.hephaestus.context.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
        when(two.visibility(target)).thenReturn(Optional.of("full"));
        assertThat(audience.covers(3, target, "full", true, false)).isTrue();
        when(origin.audience(destination)).thenReturn(Optional.empty());
        when(origin.visibility(destination)).thenReturn(Optional.of("workspace"));
        assertThat(audience.covers(3, target, "full", true, false)).isFalse();
        assertThat(audience.covers(3, target, "full", false, false)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHARED", "REVIEW"})
    void anUnlinkedGuestReadsOnlyOrdinaryPartsOfTheSelectedItemAtThatVersion(String purpose) {
        var provider = spy(new NotebookProvider(Map.of()));
        var revision = Optional.of("v1");
        var thread = new Address("note", "1", "comments", Optional.of("question"), revision);
        var body = new Address("note", "1", "body", Optional.empty(), revision);
        var internal = new Address("note", "1", "comments", Optional.of("internal"), revision);
        var other = new Address("note", "2", "body", Optional.empty(), revision);
        doReturn(Map.of(
                        "note",
                        new Kind(
                                "document",
                                "Read the note.",
                                "Filter by ID.",
                                Map.of("body", "Read the text.", "comments", "Read the discussion."),
                                Map.of(),
                                Set.of("comments"))))
                .when(provider)
                .kinds();
        doReturn(Optional.of("same")).when(provider).visibility(any(), any());
        doReturn(false).when(provider).workspaceVisible(any(), any());
        doReturn(true).when(provider).restricted(any(), eq(internal));
        var grants = mock(ItemReads.Grants.class);
        when(grants.check(any()))
                .thenReturn(new Reader(1, 2, 0, "origin", new ConnectionVersion(1, 1), Set.of("author")));
        var origin = new PartReads<>(provider.integration(), grants, purpose, mock());
        if (purpose.equals("REVIEW"))
            assertThat(origin.reviewDestination("note", "1", "v1")).isEqualTo(body);
        var audience = ConnectionReaders.sharing(origin, thread, mock(ItemReaders.class));
        var reader = new PartReads<>(provider.integration(), grants, purpose, mock(), Optional.of(audience));
        var comments = new Address("note", "1", "comments", Optional.empty(), Optional.empty());
        var atDigest = comments.at("comments-digest");
        doReturn(Optional.empty()).when(provider).visibility(any(), eq(comments.at("v1")));
        assertThat(reader.describe(body).orElseThrow().parts()).containsKey("comments");
        assertThat(reader.covers(comments)).isTrue();
        assertThat(reader.covers(atDigest)).isTrue();
        assertThat(audience.covers(2, atDigest, "different-projection", false, false))
                .isFalse();
        assertThat(reader.covers(comments.at("v1"))).isFalse();
        assertThat(reader.covers(thread)).isTrue();
        assertThat(reader.covers(body)).isTrue();
        assertThat(reader.covers(internal)).isFalse();
        assertThat(reader.covers(other)).isFalse();
        assertThat(reader.covers(body.at("v2"))).isFalse();
        assertThat(audience.covers(3, body, "same", false, false)).isFalse();
        doReturn(true).when(provider).workspaceVisible(any(), any());
        assertThat(reader.covers(other)).isFalse();
        assertThat(reader.covers(internal)).isFalse();
        assertThat(reader.open(internal)).isEqualTo(Gap.REFUSED);
        doReturn(Optional.empty()).when(provider).visibility(any(), eq(thread));
        assertThat(reader.covers(body)).isFalse();
        assertThat(reader.covers(comments)).isFalse();
        assertThat(reader.covers(atDigest)).isFalse();
    }
}
