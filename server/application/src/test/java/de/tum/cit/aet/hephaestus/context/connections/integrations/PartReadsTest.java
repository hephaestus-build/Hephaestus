package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PartReadsTest implements ItemReads.Grants {
    private static final Address A = Address.item("notebook.note", "1").at("v1");
    private static final Address B = Address.item("notebook.note", "2").at("v1");
    private static final Address TEXT_OF_A = A.part(PartType.TEXT, "text");
    private static final Page PAGE = new Page(0, 10);
    private Set<String> allowed = Set.of("1", "2");
    private int checks;
    private int revokeAt = Integer.MAX_VALUE;
    private final NotebookProvider provider = new NotebookProvider(Map.of(
            "1",
            new Note("1", "book", "author", "see [2]", Instant.EPOCH, "v1", true),
            "2",
            new Note("2", "book", "author", "next", Instant.EPOCH, "v1", true)));
    private final PartReads<Visibility> reads = new PartReads<>(provider.integration(), this, "read", mock());

    @Override
    public Reader check(Request request) {
        return new Reader(1, 2, 3, "origin", new ConnectionVersion(1, ++checks >= revokeAt ? 2 : 1), Set.of("author"));
    }

    @Override
    public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
        return Optional.of(allowed);
    }

    @Test
    void requiresAWriterOnEachPartOfAWrittenTypeAndRetainsEachPersonForErasure() {
        var type = new ItemParts.Kind(
                "thread",
                new Words("thread", "threads"),
                new ItemParts.Help("Read the messages", "By author"),
                Map.of(
                        PartType.COMMENT,
                        ItemParts.Declared.text("Messages").own().written(),
                        PartType.ATTACHMENT,
                        ItemParts.Declared.text("Files")),
                Map.of());
        var writer = new PersonIdentity(1, "person", "team");
        var reviewer = new PersonIdentity(1, "reviewer", "team");
        var signed = new ItemContent.Part(PartType.COMMENT, "first", "m1", ItemContent.Format.TEXT, "Hello")
                .by(writer, "Writer", Instant.EPOCH);
        var unknown = new ItemContent.Part(PartType.COMMENT, "second", "m2", ItemContent.Format.TEXT, "Reply");
        var file = new ItemContent.Part(PartType.ATTACHMENT, "plan.pdf", "v1", ItemContent.Format.FILE, "plan");
        var complete =
                new ItemParts.Content(new ItemContent("1", "v1", List.of(signed, file)), Set.of(), Optional.empty());
        assertEquals(Set.of(writer), complete.writers());
        assertEquals(complete, complete.checked(type));
        var mixed =
                new ItemParts.Content(new ItemContent("1", "v1", List.of(signed, unknown)), Set.of(), Optional.empty());
        assertEquals(Optional.of(Gap.INCOMPLETE), mixed.checked(type).gap());
        // A person that the item names by role is erased with it, like a writer.
        var people = new ItemParts.Content(
                new ItemContent(
                        "1",
                        "v1",
                        Map.of(),
                        List.of(new ItemContent.Person(ItemContent.Person.REVIEWER, reviewer, null)),
                        Map.of()),
                Set.of(writer),
                Optional.empty());
        assertEquals(Set.of(writer, reviewer), people.writers());
    }

    @Test
    void onlyOpensDeclaredAndAuthorizedParts() {
        assertEquals(
                List.of(TEXT_OF_A), reads.search(new Search(A, "see", PAGE)).items());
        var book = A.parts(NotebookProvider.BOOK);
        assertEquals(
                List.of(A.part(NotebookProvider.BOOK, "name")),
                reads.search(new Search(book, "", PAGE)).items());
        assertEquals(
                Gap.INCOMPLETE,
                reads.find(new Find("notebook.note", "", new Page(0, 1))).gap().orElseThrow());
        assertEquals(Gap.UNSUPPORTED, reads.open(A.parts(PartType.COMMENT)));
        assertEquals(Gap.UNSUPPORTED, reads.open(A.parts(PartType.of("notebook.page"))));
        assertEquals(Gap.UNAVAILABLE, reads.open(TEXT_OF_A.at("v2")));
        allowed = Set.of("2");
        assertEquals(Gap.REFUSED, reads.open(A));
        assertEquals(List.of(B), reads.find(new Find("notebook.note", "", PAGE)).items());
    }

    /** Only a session can ask again. A review keeps the gap. */
    @Test
    void onlyASessionHearsThatTheToolIsDown() {
        var down = spy(provider);
        doThrow(new ItemParts.AwayException(null, new IllegalStateException()))
                .when(down)
                .open(any(), any());
        assertEquals(Gap.UNAVAILABLE, new PartReads<>(down.integration(), this, "REVIEW", mock()).open(A));
        var session = new PartReads<>(down.integration(), this, "PERSONAL", mock());
        assertThrows(ItemParts.AwayException.class, () -> session.open(A));
    }

    /** The item whose message is left out is not complete, so nobody takes the message for a deleted one. */
    @Test
    void aSessionIsToldNoMessageOfAPersonWhoChoseNoAi() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var allowing = new PersonIdentity(1, "allowing", null);
        var kept = posted("1", "first", allowing);
        var talk = spy(provider);
        var note = Objects.requireNonNull(provider.kinds().get("notebook.note"));
        var parts = new HashMap<>(note.parts());
        parts.put(
                PartType.COMMENT, ItemParts.Declared.text("The comments.").own().written());
        doReturn(Map.of("notebook.note", note.withParts(parts))).when(talk).kinds();
        doReturn(Optional.of(new ItemParts.Messages(
                        List.of(kept, posted("1", "second", refusing), posted("2", "third", allowing)),
                        Set.of("1", "2"))))
                .when(talk)
                .messages(any(), any());
        PersonAiChoices choices = mock();
        when(choices.refusing(Set.of(refusing, allowing))).thenReturn(Set.of(refusing));
        var session = new PartReads<>(talk.integration(), this, "PERSONAL", choices);

        assertEquals(
                Optional.of(new ItemParts.Messages(List.of(kept, posted("2", "third", allowing)), Set.of("2"))),
                session.messages(A));
    }

    /**
     * The tool names several authors of a part, of the fields, of a list of versions and of a result. One of them chose
     * No AI. Then no answer for a model has what that person wrote with the others, and a page of Hephaestus has it.
     */
    @Test
    void oneAuthorOfSeveralWhoChoseNoAiTakesTheirWorkOutOfEachAnswerForAModel() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var allowing = new PersonIdentity(1, "allowing", null);
        var other = new PersonIdentity(1, "other", null);
        var item = Address.item("notebook.note", "1");
        var comments = item.parts(PartType.COMMENT);
        var own = comment("first", allowing);
        var joint = comment("second", other);
        var plan = new ItemContent.Part(PartType.ATTACHMENT, "plan.png", "v1", ItemContent.Format.IMAGE, "Plan");
        var draft = new ItemContent.Part(PartType.ATTACHMENT, "draft.png", "v1", ItemContent.Format.IMAGE, "Draft");
        var together = Map.of(joint.ref(), Set.of(refusing));
        var said = content(new ItemContent("1", "v1", List.of(own, joint)), Set.of(), together);
        var files = content(
                new ItemContent("1", "v1", List.of(plan, draft)),
                Set.of(),
                Map.of(plan.ref(), Set.of(allowing), draft.ref(), Set.of(allowing, refusing)));
        var fields = content(
                new ItemContent("1", "v1", Map.of("title", "Plan"), List.of(), Map.of()),
                Set.of(allowing, refusing),
                Map.of());
        var saved = content(
                new ItemContent(
                        "1",
                        "v1",
                        Map.of(),
                        List.of(),
                        Map.of(),
                        Optional.of(List.of(
                                new ItemContent.Version("2", null, refusing, null, null),
                                new ItemContent.Version("1", null, allowing, null, null))),
                        List.of()),
                Set.of(),
                Map.of());
        var first = comments.part(PartType.COMMENT, "first").at("c-first");
        var second = comments.part(PartType.COMMENT, "second").at("c-second");

        var source = spy(provider);
        var note = Objects.requireNonNull(provider.kinds().get("notebook.note"));
        var types = new HashMap<>(note.parts());
        types.put(
                PartType.COMMENT, ItemParts.Declared.text("The comments.").own().written());
        types.put(PartType.ATTACHMENT, ItemParts.Declared.text("The files."));
        doReturn(Map.of("notebook.note", note.withParts(types))).when(source).kinds();
        doReturn(Optional.of("shown")).when(source).visibility(any(), any());
        doAnswer(call -> {
                    Address asked = call.getArgument(1);
                    if (asked.partType().isEmpty()) return fields;
                    if (asked.is(PartType.ATTACHMENT)) return files;
                    return asked.partKey().isEmpty()
                            ? said
                            : content(new ItemContent("1", "v1", List.of(joint)), Set.of(), together);
                })
                .when(source)
                .open(any(), any());
        doReturn(saved).when(source).versions(any(), any());
        doReturn(new ItemParts.Candidates(List.of(first, second), Optional.empty(), Optional.empty(), Optional.of("v1"))
                        .matching(Map.of(first, List.of(Set.of(allowing)), second, List.of(Set.of(other, refusing)))))
                .when(source)
                .query(any(), any());
        var picture = new ItemParts.Image(new byte[] {1});
        doReturn(picture).when(source).image(any(), any());
        PersonAiChoices choices = mock();
        when(choices.refusing(any())).thenAnswer(call -> {
            Collection<PersonIdentity> asked = call.getArgument(0);
            return asked.contains(refusing) ? Set.of(refusing) : Set.of();
        });
        var review = new PartReads<>(source.integration(), this, "REVIEW", choices);

        var rest = (ItemParts.Content) review.open(comments);
        assertEquals(List.of(own.ref()), refs(rest.value().parts()));
        assertEquals(Optional.of(Gap.INCOMPLETE), rest.gap());
        assertTrue(rest.withheld());
        assertEquals(Set.of(allowing, other), rest.writers());
        assertEquals(Gap.REFUSED, review.open(comments.part(PartType.COMMENT, "second")));
        assertEquals(Gap.REFUSED, review.open(item));
        assertEquals(Gap.REFUSED, review.open(item.field("title")));
        var versions = (ItemParts.Content) review.versions(item);
        assertEquals(
                List.of("1"),
                versions.value().versions().orElseThrow().stream()
                        .map(ItemContent.Version::id)
                        .toList());
        assertEquals(Optional.of(Gap.INCOMPLETE), versions.gap());
        var found = review.search(new Search(comments, "word", PAGE));
        assertEquals(List.of(first), found.items());
        assertEquals(Optional.of(Gap.INCOMPLETE), found.gap());
        assertTrue(found.completeAt().isEmpty());
        var attached = item.parts(PartType.ATTACHMENT);
        assertEquals(
                picture,
                review.image(attached.part(PartType.ATTACHMENT, "plan.png").at("v1"), files));
        assertEquals(
                Gap.REFUSED,
                review.image(attached.part(PartType.ATTACHMENT, "draft.png").at("v1"), files));
        // A stored answer is asked again, so a choice after the first read counts.
        assertEquals(
                List.of(plan.ref()),
                refs(((ItemParts.Content) review.permitted(files)).value().parts()));

        var page = new PartReads<>(source.integration(), this, "VIEW", choices);
        var shown = (ItemParts.Content) page.open(comments);
        assertEquals(List.of(own.ref(), joint.ref()), refs(shown.value().parts()));
        assertTrue(shown.gap().isEmpty());
        assertEquals(
                Map.of("title", "Plan"),
                ((ItemParts.Content) page.open(item)).value().fields());
        assertEquals(
                List.of(first, second),
                page.search(new Search(comments, "word", PAGE)).items());
        assertEquals(
                picture,
                page.image(attached.part(PartType.ATTACHMENT, "draft.png").at("v1"), files));
    }

    /** The tool can name the writer before it says when they wrote. */
    @Test
    void theWriterOfACommentWithoutATimeIsAskedAndItsItemIsNotComplete() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var comments = Address.item("notebook.note", "1").parts(PartType.COMMENT);
        var thread = Map.of(PartList.THREAD, "thread");
        var dated = comment("first", new PersonIdentity(1, "allowing", null)).fields(thread);
        var undated = new ItemContent.Part(PartType.COMMENT, "second", "v1", ItemContent.Format.TEXT, "A secret")
                .fields(thread)
                .by(refusing, null, null);
        var list = new PartList(List.of(dated, undated), Optional.empty());
        PersonAiChoices choices = mock();
        when(choices.refusing(any())).thenAnswer(call -> {
            Collection<PersonIdentity> asked = call.getArgument(0);
            return asked.contains(refusing) ? Set.of(refusing) : Set.of();
        });
        var review = new PartReads<>(provider.integration(), this, "REVIEW", choices);

        var rest = (ItemParts.Content) review.permitted((ItemParts.Content) list.open(comments));
        assertEquals(List.of(dated.ref()), refs(rest.value().parts()));
        assertEquals(Optional.of(Gap.INCOMPLETE), rest.gap());
        // It has no place in the order of a talk. A session must not take it for a deleted one.
        var told = list.messages("1", key -> key, _ -> false);
        assertEquals(
                List.of("first"),
                told.messages().stream().map(ItemParts.Posted::id).toList());
        assertTrue(told.complete().isEmpty());
        assertEquals(
                Set.of("1"),
                new PartList(List.of(dated), Optional.empty())
                        .messages("1", key -> key, _ -> false)
                        .complete());
        assertTrue(new PartList(List.of(dated), Optional.of(Gap.INCOMPLETE))
                .messages("1", key -> key, _ -> false)
                .complete()
                .isEmpty());
    }

    /** Who merged an item said nothing in it. So only that person goes, and nothing of the item is missing. */
    @Test
    void aPersonWhoMergedTheItemAndChoseNoAiIsLeftOutAndTheItemStaysWhole() {
        var refusing = new PersonIdentity(1, "refusing", null);
        var author = new ItemContent.Person(ItemContent.Person.AUTHOR, new PersonIdentity(1, "allowing", null), null);
        var merger = new ItemContent.Person(ItemContent.Person.MERGED_BY, refusing, null);
        var opened = new ItemParts.Content(
                new ItemContent("1", "v1", Map.of("title", "Plan"), List.of(author, merger), Map.of()),
                Set.of(author.identity()),
                Optional.empty());
        PersonAiChoices choices = mock();
        when(choices.refusing(any())).thenAnswer(call -> {
            Collection<PersonIdentity> asked = call.getArgument(0);
            return asked.contains(refusing) ? Set.of(refusing) : Set.of();
        });

        var rest =
                (ItemParts.Content) new PartReads<>(provider.integration(), this, "REVIEW", choices).permitted(opened);
        assertEquals(List.of(author), rest.value().people());
        assertEquals(opened.value().fields(), rest.value().fields());
        assertEquals(Optional.empty(), rest.gap());
        assertFalse(rest.withheld());
        assertEquals(Set.of(author.identity()), rest.writers());
        assertEquals(opened, new PartReads<>(provider.integration(), this, "VIEW", choices).permitted(opened));
    }

    private static ItemContent.Part comment(String key, PersonIdentity writer) {
        return new ItemContent.Part(PartType.COMMENT, key, "c-" + key, ItemContent.Format.TEXT, "A word")
                .by(writer, null, Instant.EPOCH);
    }

    private static ItemParts.Content content(
            ItemContent value,
            Set<PersonIdentity> fieldAuthors,
            Map<ItemContent.PartRef, Set<PersonIdentity>> authors) {
        return new ItemParts.Content(value, Set.of(), fieldAuthors, authors, false, Optional.empty(), Optional.empty());
    }

    private static ItemParts.Posted posted(String item, String id, PersonIdentity writer) {
        return new ItemParts.Posted(item, "thread", id, false, writer, null, Instant.EPOCH, "Hello", false);
    }

    @Test
    void opensTheItemAFieldAPartAndAPassageWithOneReference() {
        var item = ((ItemParts.Content) reads.open(A)).value();
        assertEquals(Map.of("book", "book", "published", "true"), item.fields());
        assertEquals(Map.of(PartType.TEXT, 1, NotebookProvider.BOOK, 1), item.counts());
        assertEquals(
                List.of(ItemContent.Person.AUTHOR),
                item.people().stream().map(ItemContent.Person::role).toList());
        assertTrue(item.parts().isEmpty());
        // Nobody asked for the saved versions. That is not "there are none".
        assertTrue(item.versions().isEmpty());
        assertEquals(Gap.UNSUPPORTED, reads.versions(A));

        var field = ((ItemParts.Content) reads.open(A.field("book"))).value();
        assertEquals(Map.of("book", "book"), field.fields());
        assertTrue(field.people().isEmpty());
        assertEquals(Gap.UNRESOLVED, reads.open(A.field("absent")));

        var text = ((ItemParts.Content) reads.open(TEXT_OF_A)).value().parts();
        assertEquals(List.of(new ItemContent.PartRef(PartType.TEXT, "text")), refs(text));
        assertEquals("see [2]", text.getFirst().content());
        var name = ((ItemParts.Content) reads.open(A.part(NotebookProvider.BOOK, "name"))).value();
        assertEquals("book", name.parts().getFirst().content());

        var passage = ((ItemParts.Content) reads.open(TEXT_OF_A.at(Location.text("see")))).value();
        assertEquals("see [2]", passage.parts().getFirst().content());
        assertEquals(Gap.UNRESOLVED, reads.open(TEXT_OF_A.at(Location.text("absent"))));
    }

    @Test
    void readsANoteAsTheContractOfEachReaderSays() {
        var read = ReadingContract.item(reads, A);
        assertEquals(Set.of(PartType.TEXT, NotebookProvider.BOOK), read.keySet());
        assertEquals(
                "see [2]",
                Objects.requireNonNull(read.get(PartType.TEXT)).getFirst().content());
    }

    private static List<ItemContent.PartRef> refs(List<ItemContent.Part> parts) {
        return parts.stream().map(ItemContent.Part::ref).toList();
    }

    @Test
    void rejectsChangedGrantAfterQuery() {
        revokeAt = 4;
        assertThrows(SecurityException.class, () -> reads.find(new Find("notebook.note", "", PAGE)));
    }

    @Test
    void selectsOnePermittedImportPerItemBeforePaging() {
        allowed = Set.of("2");
        var second = new ItemReads.Grants() {
            @Override
            public Reader check(Request request) {
                return new Reader(1, 7, 3, "origin", new ConnectionVersion(1, 1), Set.of("author"));
            }

            @Override
            public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
                return Optional.empty();
            }
        };
        var imports = List.<ItemReads.Grants>of(this, second);
        var page = PartReads.find(provider.integration(), imports, "read", mock(), new Find("notebook.note", "", PAGE));
        assertEquals(List.of(new ItemParts.Located(7, A), new ItemParts.Located(2, B)), page.items());
        var next = PartReads.find(
                provider.integration(), imports, "read", mock(), new Find("notebook.note", "", new Page(1, 1)));
        assertEquals(List.of(new ItemParts.Located(2, B)), next.items());
        revokeAt = checks + 4;
        assertThrows(
                SecurityException.class,
                () -> PartReads.find(
                        provider.integration(), imports, "read", mock(), new Find("notebook.note", "", PAGE)));
    }

    @Test
    void distinguishesExhaustiveSearchFromAChangingOrPagedList() {
        var empty = reads.search(new Search(A, "absent", PAGE));
        assertTrue(empty.items().isEmpty());
        assertEquals(Optional.of("v1"), empty.completeAt());
        var first = reads.find(new Find("notebook.note", "", new Page(0, 1)));
        assertTrue(first.completeAt().isEmpty());
        assertEquals(Optional.of(new Page(1, 1)), first.next());
        var later = reads.find(new Find("notebook.note", "", first.next().orElseThrow()));
        assertTrue(later.next().isEmpty());
        assertTrue(later.completeAt().isEmpty());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ItemParts.Candidates(
                        List.of(), Optional.of(Gap.REFUSED), Optional.empty(), Optional.of("v1")));
    }
}
