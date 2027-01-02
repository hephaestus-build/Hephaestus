package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.AwayException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Messages;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/** A session asks at the start of a turn whether the messages that it was told still stand. */
@Tag("unit")
class ToldMessagesTest {
    private static final Instant START = Instant.parse("2026-04-04T12:00:00Z");

    private final WorkReads reads = mock(WorkReads.class);
    private final WorkItems items = mock(WorkItems.class);
    private final ItemReaders readers = mock(ItemReaders.class);
    private final PartReads<?> reader = mock(PartReads.class);
    private final RecordedScmWork recorded = mock(RecordedScmWork.class);
    private final WorkTools tools;

    ToldMessagesTest() throws IOException {
        var descriptors = mock(ItemDescriptorRegistry.class);
        when(descriptors.all()).thenReturn(List.of());
        tools = new WorkTools(reads, items, readers, descriptors, mock(), mock(), mock(), recorded);
    }

    private static Posted said(String item, String id, String text) {
        return new Posted(item, "t", id, false, new PersonIdentity(3, "mia", null), "mia", START, text, false);
    }

    private static WorkItems.Stored stored(long item, @Nullable Instant removed) {
        return new WorkItems.Stored(item, "notebook.note", removed, 2L, null, null);
    }

    @BeforeEach
    void connect() {
        when(items.items(anyLong(), any())).thenReturn(List.of(stored(4, null)));
        var address = Address.item("notebook.note", "4").parts(PartType.TEXT).at("v1");
        when(readers.shared(1, 2L, "notebook.note", "4")).thenReturn(new ItemReaders.Destination(reader, address));
        when(reader.connectionId()).thenReturn(2L);
    }

    private void now(Set<String> complete, Posted... messages) {
        when(reader.messages(any())).thenReturn(Optional.of(new Messages(List.of(messages), complete)));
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
        assertThat(tools.compare(1, 0, TOLD).gone()).extracting(Told::id).containsExactly("edited", "deleted");
    }

    /** A list that is cut shows only the changes of what it holds. */
    @Test
    void aMessageMissingInAPartialListIsNotDeleted() {
        now(Set.of(), said("4", "stays", "The build is green."), said("4", "edited", "12 of 12 checks passed."));
        assertThat(tools.compare(1, 0, TOLD).gone()).extracting(Told::id).containsExactly("edited");
    }

    /** Who may not read says the same again. A tool that gives no answer can say more later. */
    @Test
    void tellsWorkThatNobodyCanReadFromAToolThatGivesNoAnswer() {
        when(reader.messages(any())).thenReturn(Optional.empty());
        assertThat(tools.compare(1, 0, TOLD))
                .isEqualTo(new WorkTools.Comparison(List.of(), Set.of(), Set.of("4"), Map.of()));
        when(reader.messages(any())).thenThrow(new AwayException(START, new IllegalStateException()));
        assertThat(tools.compare(1, 0, TOLD))
                .isEqualTo(new WorkTools.Comparison(List.of(), Set.of(), Set.of(), Map.of("4", Optional.of(START))));
        // The news for a question is missing then, and the session asks again.
        assertThat(tools.messages(1, 4)).isEmpty();
        when(readers.shared(1, 2L, "notebook.note", "4")).thenThrow(new SecurityException());
        assertThat(tools.compare(1, 0, TOLD).unread()).containsExactly("4");
        when(readers.personal(1, 7)).thenThrow(new SecurityException());
        assertThat(tools.compare(1, 7, TOLD).unread()).containsExactly("4");
    }

    /** One message on each of fifty items. The third one was deleted. */
    private List<Told> fifty(Answer<Optional<Messages>> tool) {
        var all = LongStream.rangeClosed(1, 50).boxed().toList();
        when(items.items(anyLong(), any()))
                .thenAnswer(call -> call.<Set<Long>>getArgument(1).stream()
                        .map(item -> stored(item, null))
                        .toList());
        when(readers.shared(anyLong(), anyLong(), any(), any())).thenAnswer(call -> {
            var address = Address.item("notebook.note", call.<String>getArgument(3))
                    .parts(PartType.TEXT)
                    .at("v1");
            return new ItemReaders.Destination(reader, address);
        });
        when(reader.messages(any())).thenAnswer(tool);
        return all.stream()
                .map(item -> Told.of(said(Long.toString(item), "m", "The build is green."), null))
                .toList();
    }

    private static Optional<Messages> read(String item) {
        return Optional.of(new Messages(
                item.equals("3") ? List.of() : List.of(said(item, "m", "The build is green.")), Set.of(item)));
    }

    @Test
    void comparesFiftyItemsWithASlowTool() {
        var told = fifty(call -> {
            Thread.sleep(100);
            return read(call.<Address>getArgument(0).item());
        });
        var found = tools.compare(1, 0, told, Duration.ofSeconds(4));
        assertThat(found.compared()).hasSize(50);
        assertThat(found.gone()).extracting(Told::item).containsExactly("3");
    }

    /** The other items stay open, so the next call can go on with them. */
    @Test
    void keepsWhatIsDoneWhenTheTimeEnds() {
        var told = fifty(call -> {
            var item = call.<Address>getArgument(0).item();
            if (Long.parseLong(item) > 5) Thread.sleep(60_000);
            return read(item);
        });
        long start = System.nanoTime();
        var found = tools.compare(1, 0, told, Duration.ofMillis(700));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(found.compared()).containsExactlyInAnyOrder("1", "2", "3", "4", "5");
        assertThat(found.gone()).extracting(Told::item).containsExactly("3");
        assertThat(found.unread()).isEmpty();
        assertThat(found.away()).isEmpty();
    }

    @Test
    void asksAToolNoMoreAfterItNamedALimit() {
        var asked = new AtomicInteger();
        var told = fifty(_ -> {
            asked.incrementAndGet();
            throw new AwayException(START, new IllegalStateException());
        });
        var found = tools.compare(1, 0, told);
        assertThat(found.away()).hasSize(50);
        assertThat(found.away().values()).contains(Optional.of(START));
        // Those that started at the same time did not know it yet.
        assertThat(asked.get()).isLessThanOrEqualTo(8);
    }

    /** All threads of a channel come with one read. */
    @Test
    void readsAChannelOnceForAllItsThreads() {
        var asked = new AtomicInteger();
        var everything = LongStream.rangeClosed(1, 50).mapToObj(Long::toString).collect(Collectors.toSet());
        var told = fifty(_ -> {
            asked.incrementAndGet();
            return Optional.of(new Messages(List.of(), everything));
        });
        assertThat(tools.compare(1, 0, told).gone()).hasSize(50);
        assertThat(asked.get()).isLessThanOrEqualTo(8);
    }

    @Test
    void everythingOnRemovedWorkIsGone() {
        when(items.items(anyLong(), any())).thenReturn(List.of(stored(4, START)));
        var found = tools.compare(1, 0, TOLD);
        assertThat(found.gone()).isEqualTo(TOLD);
        assertThat(found.compared()).containsExactly("4");
        verifyNoInteractions(reader);
    }

    /** A person can have read work on a connection that is not the first one. */
    @Test
    void readsForAPersonWithTheReaderOfThatPerson() {
        PartReads<?> other = mock(PartReads.class);
        when(other.connectionId()).thenReturn(9L);
        when(readers.personal(1, 7)).thenReturn(other);
        when(readers.linked(other)).thenReturn(List.of(reader));
        now(Set.of("4"), said("4", "stays", "The build is green."), said("4", "edited", "3 of 12 checks passed."));
        assertThat(tools.compare(1, 7, TOLD).gone()).extracting(Told::id).containsExactly("deleted");
    }

    private static final JsonNode TALK = new JsonMapper().readTree("{\"item\":\"item:4\",\"partType\":\"comment\"}");

    private void openable() {
        var kind = new Kind(
                "notebook.note",
                new Words("note", "notes"),
                new Help("Read.", "Find."),
                Map.of(
                        PartType.COMMENT,
                        Declared.text("The comments.").own().written(),
                        PartType.CHANGED_FILE,
                        Declared.text("The changed files.")),
                Map.of());
        when(reader.workspaceId()).thenReturn(1L);
        when(reader.purpose()).thenReturn("PERSONAL");
        when(reader.kinds()).thenReturn(Map.of("notebook.note", kind));
        when(reader.covers(any())).thenReturn(true);
        when(reader.describe(any())).thenReturn(Optional.of(kind));
        when(readers.personal(1, 7)).thenReturn(reader);
        when(items.kinds(1, Set.of(4L))).thenReturn(Map.of(4L, "notebook.note"));
        when(reads.previous(any(), any())).thenReturn(Optional.empty());
    }

    /** Words that are gone end a question. A tool that is down does not, so the session must see which one it is. */
    @Test
    void tellsWordsThatAreGoneFromAToolThatIsDown() {
        openable();
        now(Set.of("4"));
        when(reads.open(any(), any(Address.class)))
                .thenReturn(new WorkReads.Unread(Gap.UNAVAILABLE))
                .thenThrow(new AwayException(null, new IllegalStateException()));
        var gone = tools.personal(1, 7, UUID.randomUUID(), "open", TALK);
        assertThat(gone.path("reason").asString()).isEqualTo("unavailable");
        assertThat(gone.has("away")).isFalse();
        assertThat(tools.personal(1, 7, UUID.randomUUID(), "open", TALK))
                .isEqualTo(((ObjectNode) gone.deepCopy()).put("away", true));
    }

    /** The code is the work of more people than the change names, so an erasure asks which repository a session read. */
    @Test
    void namesTheRepositoryOnlyOfAnAnswerWithItsCode() {
        openable();
        now(Set.of("4"));
        when(reads.open(any(), any(Address.class))).thenAnswer(call -> {
            var address = call.<Address>getArgument(1);
            var part = new ItemContent.Part(
                    address.partType().orElseThrow(), "one", "v1", ItemContent.Format.TEXT, "Hello.");
            return new WorkReads.Opened(
                    new WorkReads.Reference(address, UUID.randomUUID()),
                    new ItemContent("4", "v1", List.of(part)),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    List.of());
        });
        when(recorded.repositoryItem(1, 4)).thenReturn(Optional.of(40L));
        var change = new JsonMapper().readTree("{\"item\":\"item:4\",\"partType\":\"changed_file\"}");

        assertThat(tools.personal(1, 7, UUID.randomUUID(), "open", change)
                        .path("code")
                        .asString())
                .isEqualTo("40");
        assertThat(tools.personal(1, 7, UUID.randomUUID(), "open", TALK).has("code"))
                .isFalse();

        when(recorded.repositoryItem(1, 4)).thenReturn(Optional.empty());
        assertThat(tools.personal(1, 7, UUID.randomUUID(), "open", change).get("code"))
                .as("code of a repository that nobody can name")
                .isEqualTo(StringNode.valueOf(""));
    }

    /** Only the messages that the opened list shows count as told. */
    @Test
    void namesTheMessagesThatAnOpenedPartShows() {
        openable();
        var address = Address.item("notebook.note", "4").parts(PartType.COMMENT).at("v1");
        when(reads.open(any(), any(Address.class)))
                .thenReturn(new WorkReads.Opened(
                        new WorkReads.Reference(address, UUID.randomUUID()),
                        new ItemContent(
                                "4",
                                "v1",
                                List.of(new ItemContent.Part(
                                        PartType.COMMENT, "c1", "v1", ItemContent.Format.TEXT, "Hello."))),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        List.of()));
        now(Set.of("4"), said("4", "c1", "Hello."), said("4", "c11", "Not shown."));
        var answer = tools.personal(1, 7, UUID.randomUUID(), "open", TALK);
        assertThat(answer.path("told")).singleElement().satisfies(one -> {
            assertThat(one.path("id").asString()).isEqualTo("c1");
            assertThat(one.path("words").asString())
                    .isEqualTo(Told.of(said("4", "c1", "Hello."), null).words());
        });

        // A comment of a submitted review is a message of its pull request.
        now(Set.of("3"), said("3", "c1", "Hello."));
        answer = tools.personal(1, 7, UUID.randomUUID(), "open", TALK);
        assertThat(answer.path("told").path(0).path("item").asString()).isEqualTo("3");

        // Nobody can name the messages now. So the next comparison ends this copy.
        when(reader.messages(any())).thenThrow(new AwayException(null, new IllegalStateException()));
        answer = tools.personal(1, 7, UUID.randomUUID(), "open", TALK);
        var unknown =
                List.of(new Told("4", answer.path("told").path(0).path("id").asString(), "", null));
        assertThat(tools.compare(1, 7, unknown).gone()).isEmpty();
        // A review says only what is left of its pull request.
        for (var complete : List.of("4", "3")) {
            doReturn(Optional.of(new Messages(List.of(said(complete, "c1", "Hello.")), Set.of(complete))))
                    .when(reader)
                    .messages(any());
            var found = tools.compare(1, 7, unknown);
            assertThat(found.gone()).isEqualTo(unknown);
            assertThat(found.compared()).containsExactly("4");
        }
    }
}
