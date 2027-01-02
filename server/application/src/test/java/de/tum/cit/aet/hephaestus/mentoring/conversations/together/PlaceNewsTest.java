package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PlaceNewsTest {
    private static final Instant START = Instant.parse("2026-04-04T12:00:00Z");

    /** A channel: a root stands at the top level, and its thread has the id of the root. */
    private static Posted said(int minute, String thread, String writer, String text) {
        String id = "m" + minute;
        return new Posted(
                "item-" + thread,
                thread,
                id,
                id.equals(thread),
                new PersonIdentity(3, writer, "T1"),
                writer.equals("lee") ? null : writer,
                START.plusSeconds(60L * minute),
                text,
                false);
    }

    private final List<Posted> channel = List.of(
            said(1, "m1", "mia", "The release is today."),
            said(2, "m1", "jonas", "Who does it?"),
            said(3, "m3", "lee", "The build is red."),
            said(4, "m3", "bot", "A test fails."),
            said(5, "m1", "mia", "@Hephaestus is the build green?"),
            said(6, "m3", "jonas", "Fixed."));

    private static List<String> texts(List<PlaceNews.Line> lines) {
        return lines.stream().map(PlaceNews.Line::text).toList();
    }

    @Test
    void aNewConversationHearsItsThreadTheTopLevelAndOneLineForEachOtherThread() {
        var news = PlaceNews.of(channel, "bot", "m1", false, "m5", Optional.empty());
        assertThat(texts(news.here())).containsExactly("The release is today.", "Who does it?");
        assertThat(news.top())
                .containsExactly(new PlaceNews.Line(
                        null, new PersonIdentity(3, "lee", "T1"), START.plusSeconds(180), "The build is red."));
        assertThat(news.others()).singleElement().satisfies(other -> {
            assertThat(other.thread()).isEqualTo("m3");
            assertThat(other.messages()).isEqualTo(1);
            assertThat(other.first().text()).isEqualTo("The build is red.");
            // Hephaestus itself has neither a name nor an identity here.
            assertThat(other.last()).isEqualTo(new PlaceNews.Line(null, null, START.plusSeconds(240), "A test fails."));
        });
        assertThat(news.items()).containsExactlyInAnyOrder("item-m1", "item-m3");
        assertThat(news.fromTop()).isFalse();
        assertThat(news.nameless()).containsExactly(new PersonIdentity(3, "lee", "T1"));
    }

    @Test
    void theNextQuestionHearsOnlyWhatCameAfterTheLastOne() {
        var first = PlaceNews.of(channel, "bot", "m1", false, "m5", Optional.empty());
        var later = new ArrayList<>(channel);
        later.add(said(7, "m1", "bot", "It is red."));
        // The session remembers its own answer. A conversation that is built again does not.
        assertThat(texts(PlaceNews.of(later, "bot", "m1", false, "m9", Optional.of(first.read()))
                        .here()))
                .isEmpty();
        assertThat(PlaceNews.of(later, "bot", "m1", false, "m9", Optional.empty())
                        .here())
                .contains(new PlaceNews.Line(null, null, START.plusSeconds(420), "It is red."));
        later.add(said(8, "m8", "mia", "@Hephaestus and now?"));
        later.add(said(9, "m1", "jonas", "@Hephaestus and now?"));
        var next = PlaceNews.of(later, "bot", "m1", false, "m9", Optional.of(first.read()));
        assertThat(next.here()).isEmpty();
        assertThat(texts(next.top())).containsExactly("@Hephaestus and now?");
        assertThat(next.others())
                .singleElement()
                .satisfies(other -> assertThat(other.last().text()).isEqualTo("Fixed."));
        var again = PlaceNews.of(later, "bot", "m1", false, "m9", Optional.of(next.read()));
        assertThat(again.top()).isEmpty();
        assertThat(again.others()).isEmpty();
        assertThat(again.read()).isEqualTo(next.read());
        assertThat(PlaceNews.of(later, "bot", "m8", false, "m8", Optional.empty())
                        .fromTop())
                .isTrue();
    }

    /** The session asks later for exactly these messages again. So it must know them, and how much of each it was told. */
    @Test
    void namesEveryMessageThatALineShows() {
        var news = PlaceNews.of(channel, "bot", "m1", false, "m5", Optional.empty());
        assertThat(news.told())
                .extracting(heard -> heard.message().id())
                .containsExactlyInAnyOrder("m1", "m2", "m3", "m3", "m4");
        var long1 = said(1, "m1", "mia", "a".repeat(300));
        var line = PlaceNews.of(List.of(long1, said(2, "m2", "mia", "?")), "bot", "m2", false, "m2", Optional.empty())
                .told()
                .getFirst()
                .message();
        assertThat(line.stands(long1)).isTrue();
        assertThat(line.stands(said(1, "m1", "mia", "a".repeat(299)))).isFalse();
        var start = Told.of(long1, 240);
        assertThat(start.stands(said(1, "m1", "mia", "a".repeat(300) + " and more")))
                .isTrue();
        assertThat(start.stands(said(1, "m1", "mia", "b" + "a".repeat(299)))).isFalse();
    }

    @Test
    void aResolvedThreadIsNoPartOfTheTalk() {
        var closed = new Posted("4", "t", "t", false, new PersonIdentity(3, "mia", null), "mia", START, "Done.", true);
        var news = PlaceNews.of(List.of(closed), "bot", "q", false, "q", Optional.empty());
        assertThat(news.others()).isEmpty();
        assertThat(news.told()).isEmpty();
    }

    /** The comments on a pull request open no thread. Everybody reads them, so they are one conversation. */
    @Test
    void theCommentsOnAnItemAreOneConversation() {
        var comments = List.of(
                comment("issue:1", true, "mia", "First."),
                comment("issue:2", true, "bot", "Second."),
                comment("7", false, "jonas", "On a line."),
                comment("issue:3", true, "mia", "@Hephaestus third?"));
        var news = PlaceNews.of(comments, "bot", "issue:3", true, "issue:3", Optional.empty());
        assertThat(texts(news.here())).containsExactly("First.", "Second.");
        assertThat(news.top()).isEmpty();
        assertThat(news.others()).extracting(PlaceNews.Other::thread).containsExactly("7");
        assertThat(news.fromTop()).isTrue();
    }

    private static Posted comment(String thread, boolean top, String writer, String text) {
        return new Posted("4", thread, thread, top, new PersonIdentity(3, writer, null), writer, START, text, false);
    }

    @Test
    void keepsTheNewestOfALongThreadAndSaysThatMoreIsThere() {
        var messages = new ArrayList<Posted>();
        for (int minute = 1; minute <= 200; minute++) messages.add(said(minute, "m1", "mia", "Line " + minute));
        var news = PlaceNews.of(messages, "bot", "m1", false, "m200", Optional.empty());
        assertThat(news.here()).hasSize(60);
        assertThat(news.here().getLast().text()).isEqualTo("Line 199");
        assertThat(news.more()).isTrue();
        var large = List.of(said(1, "m1", "mia", "😀".repeat(5_000)), said(2, "m1", "mia", "?"));
        var cut = PlaceNews.of(large, "bot", "m1", false, "m2", Optional.empty())
                .here()
                .getFirst()
                .text();
        assertThat(cut.length()).isLessThanOrEqualTo(4_001);
        assertThat(cut).endsWith("😀…");
    }
}
