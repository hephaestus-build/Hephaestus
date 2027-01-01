package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Note;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PartReadsTest implements ItemReads.Grants {
    private static final Address A = new Address("note", "1", "body", Optional.empty(), Optional.of("v1"));
    private static final Address B = new Address("note", "2", "body", Optional.empty(), Optional.of("v1"));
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
    void requiresAnAuthorOnEveryDeclaredPlaceAndRetainsEachWriterForErasure() {
        var type = new ItemParts.Kind(
                "conversation",
                "Read the messages",
                "By author",
                Map.of("body", "Messages"),
                Map.of(),
                Set.of(),
                Set.of("body"));
        var writer = new PersonIdentity(1, "person", "team");
        var byline = new ItemContent.Byline(writer, "Writer", Instant.EPOCH, "message-version");
        var signed = new ItemContent.Part("first", ItemContent.Kind.TEXT, "Hello", List.of(), byline);
        var unknown = new ItemContent.Part("second", ItemContent.Kind.TEXT, "Reply", List.of());
        var complete = new ItemParts.Content(new ItemContent("1", "v1", List.of(signed)), Set.of(), Optional.empty());
        assertEquals(Set.of(writer), complete.writers());
        assertEquals(complete, complete.checked(type, A));
        var mixed =
                new ItemParts.Content(new ItemContent("1", "v1", List.of(signed, unknown)), Set.of(), Optional.empty());
        assertEquals(Optional.of(Gap.INCOMPLETE), mixed.checked(type, A).gap());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ItemParts.Kind(
                        "conversation",
                        "Read",
                        "By author",
                        Map.of("body", "Messages"),
                        Map.of(),
                        Set.of(),
                        Set.of("typo")));
    }

    @Test
    void cannotAskAnIntegrationForRelationsBetweenItems() {
        assertEquals(
                Optional.of(Gap.UNSUPPORTED),
                reads.follow(new Follow(A, "mentions", false, PAGE)).gap());
        assertEquals(
                Optional.of(Gap.UNSUPPORTED),
                reads.follow(new Follow(B, "mentions", true, PAGE)).gap());
    }

    @Test
    void onlyOpensDeclaredAndAuthorizedParts() {
        assertEquals(List.of(A), reads.search(new Search(A, "see", PAGE)).items());
        assertEquals(
                Gap.INCOMPLETE,
                reads.find(new Find("note", "", new Page(0, 1))).gap().orElseThrow());
        assertEquals(Gap.UNSUPPORTED, reads.open(new Address("note", "1", "private", Optional.empty(), A.version())));
        assertEquals(Gap.UNAVAILABLE, reads.open(A.at("v2")));
        allowed = Set.of("2");
        assertEquals(Gap.REFUSED, reads.open(A));
        assertEquals(List.of(B), reads.find(new Find("note", "", PAGE)).items());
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
        doReturn(Optional.of("body")).when(talk).discussionPart("note");
        doReturn(Optional.of(new ItemParts.Messages(
                        List.of(kept, posted("1", "second", refusing), posted("2", "third", allowing)),
                        Set.of("1", "2"))))
                .when(talk)
                .discussion(any(), any());
        PersonAiChoices choices = mock();
        when(choices.refusing(Set.of(refusing, allowing))).thenReturn(Set.of(refusing));
        var session = new PartReads<>(talk.integration(), this, "PERSONAL", choices);

        assertEquals(
                Optional.of(new ItemParts.Messages(List.of(kept, posted("2", "third", allowing)), Set.of("2"))),
                session.discussion(A));
    }

    private static ItemParts.Posted posted(String item, String id, PersonIdentity writer) {
        return new ItemParts.Posted(item, "thread", id, false, writer, null, Instant.EPOCH, "Hello", false);
    }

    @Test
    void rejectsChangedGrantAfterQuery() {
        revokeAt = 4;
        assertThrows(SecurityException.class, () -> reads.find(new Find("note", "", PAGE)));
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
        var page = PartReads.find(provider.integration(), imports, "read", mock(), new Find("note", "", PAGE));
        assertEquals(
                List.of(new ItemParts.Located(7, A, Optional.empty()), new ItemParts.Located(2, B, Optional.empty())),
                page.items());
        var next =
                PartReads.find(provider.integration(), imports, "read", mock(), new Find("note", "", new Page(1, 1)));
        assertEquals(List.of(new ItemParts.Located(2, B, Optional.empty())), next.items());
        revokeAt = checks + 4;
        assertThrows(
                SecurityException.class,
                () -> PartReads.find(provider.integration(), imports, "read", mock(), new Find("note", "", PAGE)));
    }

    @Test
    void distinguishesExhaustiveSearchFromAChangingOrPagedList() {
        var empty = reads.search(new Search(A, "absent", PAGE));
        assertTrue(empty.items().isEmpty());
        assertEquals(Optional.of("v1"), empty.completeAt());
        var first = reads.find(new Find("note", "", new Page(0, 1)));
        assertTrue(first.completeAt().isEmpty());
        assertEquals(Optional.of(new Page(1, 1)), first.next());
        var later = reads.find(new Find("note", "", first.next().orElseThrow()));
        assertTrue(later.next().isEmpty());
        assertTrue(later.completeAt().isEmpty());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ItemParts.Candidates(
                        List.of(), Optional.of(Gap.REFUSED), Optional.empty(), Optional.of("v1")));
    }
}
