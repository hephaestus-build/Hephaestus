package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Messages;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A session asks at the start of a turn whether the messages that it was told still stand. */
@Tag("unit")
class ToldMessagesTest {
    private static final Instant START = Instant.parse("2026-04-04T12:00:00Z");

    private final WorkReads reads = mock(WorkReads.class);
    private final WorkItems items = mock(WorkItems.class);
    private final ItemReaders readers = mock(ItemReaders.class);
    private final PartReads<?> reader = mock(PartReads.class);
    private final WorkTools tools;

    ToldMessagesTest() throws IOException {
        var descriptors = mock(ItemDescriptorRegistry.class);
        when(descriptors.all()).thenReturn(List.of());
        tools = new WorkTools(reads, items, readers, descriptors, mock(), mock(), mock());
    }

    private static Posted said(String item, String id, String text) {
        return new Posted(item, "t", id, false, new PersonIdentity(3, "mia", null), "mia", START, text, false);
    }

    private static WorkItems.Stored stored(long item, @Nullable Instant removed) {
        return new WorkItems.Stored(item, "note", removed, 2L, null, null);
    }

    @BeforeEach
    void connect() {
        when(items.items(anyLong(), any())).thenReturn(List.of(stored(4, null)));
        var address = new Address("note", "4", "body", Optional.empty(), Optional.of("v1"));
        when(readers.shared(1, 2L, "note", "4")).thenReturn(new ItemReaders.Destination(reader, address));
        when(reader.connectionId()).thenReturn(2L);
        when(reader.discussionPart("note")).thenReturn(Optional.of("talk"));
    }

    private void now(Set<String> complete, Posted... messages) {
        when(reader.discussion(any())).thenReturn(Optional.of(new Messages(List.of(messages), complete)));
    }

    private static final List<Told> TOLD = List.of(
            Told.of(said("4", "stays", "The build is green."), null),
            Told.of(said("4", "edited", "3 of 12 checks passed."), 240),
            Told.of(said("4", "deleted", "The password is heron."), null));

    @Test
    void findsAnEditAndADeletionThatNobodyReported() {
        now(
                Set.of("4"),
                said("4", "stays", "The build is green."),
                said("4", "edited", "12 of 12 checks passed."),
                said("4", "new", "Nobody was told this."));
        assertThat(tools.gone(1, 0, TOLD)).extracting(Told::id).containsExactly("edited", "deleted");
    }

    /** A list that is cut shows only the changes of what it holds. */
    @Test
    void aMessageMissingInAPartialListIsNotDeleted() {
        now(Set.of(), said("4", "stays", "The build is green."), said("4", "edited", "12 of 12 checks passed."));
        assertThat(tools.gone(1, 0, TOLD)).extracting(Told::id).containsExactly("edited");
    }

    @Test
    void endsNothingWhileTheToolCannotSay() {
        when(reader.discussion(any())).thenReturn(Optional.empty());
        assertThat(tools.gone(1, 0, TOLD)).isEmpty();
        when(readers.shared(1, 2L, "note", "4")).thenThrow(new SecurityException());
        assertThat(tools.gone(1, 0, TOLD)).isEmpty();
    }

    @Test
    void everythingOnRemovedWorkIsGone() {
        when(items.items(anyLong(), any())).thenReturn(List.of(stored(4, START)));
        assertThat(tools.gone(1, 0, TOLD)).isEqualTo(TOLD);
    }

    /** A person can have read work on a connection that is not the first one. */
    @Test
    void readsForAPersonWithTheReaderOfThatPerson() {
        PartReads<?> other = mock(PartReads.class);
        when(other.connectionId()).thenReturn(9L);
        when(readers.personal(1, 7)).thenReturn(other);
        when(readers.linked(other)).thenReturn(List.of(reader));
        now(Set.of("4"), said("4", "stays", "The build is green."), said("4", "edited", "3 of 12 checks passed."));
        assertThat(tools.gone(1, 7, TOLD)).extracting(Told::id).containsExactly("deleted");
    }

    /** The places of an opened part carry the field too. Only the messages that it shows count as told. */
    @Test
    void namesTheMessagesThatAnOpenedPartShows() {
        var kind = new Kind("note", "Read.", "Find.", Map.of("talk", "The comments."), Map.of(), Set.of("talk"));
        when(reader.workspaceId()).thenReturn(1L);
        when(reader.purpose()).thenReturn("PERSONAL");
        when(reader.kinds()).thenReturn(Map.of("note", kind));
        when(reader.covers(any())).thenReturn(true);
        when(reader.describe(any())).thenReturn(Optional.of(kind));
        when(readers.personal(1, 7)).thenReturn(reader);
        when(items.kinds(1, Set.of(4L))).thenReturn(Map.of(4L, "note"));
        when(reads.previous(any(), any())).thenReturn(Optional.empty());
        var address = new Address("note", "4", "talk", Optional.empty(), Optional.of("v1"));
        when(reads.open(any(), any(Address.class)))
                .thenReturn(new WorkReads.Opened(
                        new WorkReads.Reference(address, UUID.randomUUID()),
                        new ItemContent(
                                "4",
                                "v1",
                                List.of(
                                        new ItemContent.Part("c1:thread", ItemContent.Kind.TEXT, "t", List.of()),
                                        new ItemContent.Part("c1:body", ItemContent.Kind.TEXT, "Hello.", List.of()))),
                        Optional.empty(),
                        Optional.empty(),
                        List.of()));
        var input = new JsonMapper().readTree("{\"item\":\"item:4\",\"part\":\"talk\"}");

        now(Set.of("4"), said("4", "c1", "Hello."), said("4", "c11", "Not shown."));
        var answer = tools.personal(1, 7, UUID.randomUUID(), "open", input);
        assertThat(answer.path("told")).singleElement().satisfies(one -> {
            assertThat(one.path("id").asString()).isEqualTo("c1");
            assertThat(one.path("words").asString())
                    .isEqualTo(Told.of(said("4", "c1", "Hello."), null).words());
        });

        // Nobody can name the messages now. So the next comparison ends this copy.
        when(reader.discussion(any())).thenReturn(Optional.empty());
        answer = tools.personal(1, 7, UUID.randomUUID(), "open", input);
        now(Set.of("4"), said("4", "c1", "Hello."));
        var unknown = answer.path("told").path(0);
        assertThat(tools.gone(1, 7, List.of(new Told("4", unknown.path("id").asString(), "", null))))
                .hasSize(1);
    }
}
