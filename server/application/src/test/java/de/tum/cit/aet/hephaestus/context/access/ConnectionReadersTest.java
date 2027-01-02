package de.tum.cit.aet.hephaestus.context.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSources;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSources.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.beans.factory.ObjectProvider;

@Tag("unit")
class ConnectionReadersTest {
    @Test
    void requiresTheSameProjectionForEveryReaderAndRepeatsTheCheckAtDelivery() {
        var destination = Address.item("thread", "1").parts(PartType.COMMENT);
        var target = Address.item("document", "2").at("v1").part(PartType.TEXT, "text");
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

    @Test
    void onlyAToolThatTheWorkspaceUsesCanBeAway() {
        var connections = mock(ConnectionSources.class);
        var catalog = mock(IntegrationCatalog.class);
        var paused = mock(SourceConnectionRow.class);
        when(paused.kind()).thenReturn(IntegrationKind.FIGMA);
        when(paused.state()).thenReturn(ConnectionState.ACTIVE);
        when(paused.pausedAt()).thenReturn(Instant.EPOCH);
        var config = mock(ConnectionConfig.class);
        when(config.kind()).thenReturn(IntegrationKind.FIGMA);
        when(paused.config()).thenReturn(config);
        when(catalog.turnedOn(IntegrationKind.FIGMA)).thenReturn(true);
        when(connections.findActiveOrNamed(1, null)).thenReturn(List.of());
        when(connections.findActiveOrNamed(2, null)).thenReturn(List.of(paused));
        ObjectProvider<Integration<?, ?, ?, ?>> figma = mock();
        Integration<?, ?, ?, ?> integration = mock(Integration.class, Answers.RETURNS_DEEP_STUBS);
        when(integration.connect().provider()).thenReturn("figma");
        when(integration.read().parts().kinds()).thenReturn(Map.of("figma.file", mock(Kind.class)));
        when(figma.stream()).thenAnswer(_ -> Stream.of(integration));
        var readers = new ConnectionReaders(
                connections, catalog, figma, mock(), mock(), mock(), mock(), Clock.systemUTC(), mock());
        var query = new Find("figma.file", "", new Page(0, 20));

        var unused = readers.find(1, "figma", 5, ItemReaders.Purpose.VIEW, query);
        var away = readers.find(2, "figma", 5, ItemReaders.Purpose.VIEW, query);

        assertThat(unused.gap()).isEmpty();
        assertThat(unused.items()).isEmpty();
        assertThat(away.gap()).contains(Gap.UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHARED", "REVIEW"})
    void anUnlinkedGuestReadsOnlyOrdinaryPartsOfTheSelectedItemAtThatVersion(String purpose) {
        var provider = spy(new NotebookProvider(Map.of()));
        var note = Address.item("notebook.note", "1").at("v1");
        var thread = note.part(PartType.COMMENT, "question");
        var body = note.part(PartType.TEXT, "text");
        var internal = note.part(PartType.COMMENT, "internal");
        var other = Address.item("notebook.note", "2").at("v1").part(PartType.TEXT, "text");
        doReturn(Map.of(
                        "notebook.note",
                        new Kind(
                                "document",
                                new Words("note", "notes"),
                                new Help("Read the note.", "Filter by ID."),
                                Map.of(
                                        PartType.TEXT,
                                        Declared.text("Read the text."),
                                        PartType.COMMENT,
                                        Declared.text("Read the discussion.").own()),
                                Map.of())))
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
            assertThat(origin.reviewDestination("notebook.note", "1", "v1")).isEqualTo(note);
        var audience = ConnectionReaders.sharing(origin, thread, mock(ItemReaders.class));
        var reader = new PartReads<>(provider.integration(), grants, purpose, mock(), Optional.of(audience));
        var comments = note.now().parts(PartType.COMMENT);
        var atDigest = comments.at("comments-digest");
        doReturn(Optional.empty()).when(provider).visibility(any(), eq(comments.at("v1")));
        assertThat(reader.describe(body).orElseThrow().parts()).containsKey(PartType.COMMENT);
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
