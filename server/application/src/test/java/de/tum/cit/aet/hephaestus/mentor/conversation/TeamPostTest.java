package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TeamPostTest extends BaseUnitTest {

    private static final TeamPost.Source CITED = source(0, TeamMessageSourceKind.RESULT, true);
    private static final TeamPost.Source QUESTION = source(1, TeamMessageSourceKind.MESSAGE, true);
    private static final TeamPost.NotComposed SILENT = new TeamPost.NotComposed();

    @Test
    void shouldBuildFeedbackAnswersAndTheLineWithoutContent() {
        var feedback = new TeamPost.Composed("Look at the label", choice(2, 0), List.of(revisit(0)));
        post(TeamMessageKind.REVIEW_FEEDBACK, feedback, CITED);
        post(TeamMessageKind.REVIEW_FEEDBACK, SILENT);
        post(TeamMessageKind.ANSWER, text("It does"), CITED, QUESTION);
    }

    @Test
    void shouldNotBuildAPostThatNoDiscussionMayHold() {
        refused(TeamMessageKind.MEMBER, text("We keep it"), CITED);
        refused(TeamMessageKind.ANSWER, SILENT);
        refused(TeamMessageKind.REVIEW_FEEDBACK, SILENT, CITED);
        refused(TeamMessageKind.REVIEW_FEEDBACK, text("Look"));
        refused(TeamMessageKind.REVIEW_FEEDBACK, text("Look"), source(0, TeamMessageSourceKind.RESULT, false));
        refused(TeamMessageKind.REVIEW_FEEDBACK, text("Look"), CITED, source(0, TeamMessageSourceKind.VERSION, false));
        refused(TeamMessageKind.ANSWER, text("It does"), CITED);
        refused(TeamMessageKind.ANSWER, new TeamPost.Composed("It does", choice(2, 0), List.of()), CITED, QUESTION);
        refused(TeamMessageKind.ANSWER, new TeamPost.Composed("It does", null, List.of(revisit(0))), CITED, QUESTION);
        refused(TeamMessageKind.REVIEW_FEEDBACK, new TeamPost.Composed("Look", choice(2, 7), List.of()), CITED);
        refused(TeamMessageKind.REVIEW_FEEDBACK, new TeamPost.Composed("Look", null, List.of(revisit(7))), CITED);
    }

    @Test
    void shouldNotBuildABodyThatTheDatabaseWouldChangeOrAChoiceOfAnotherSize() {
        for (String body : List.of("", " \n", "a\0b", "half \ud800 pair")) {
            assertThatThrownBy(() -> text(body)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(text("whole 😀 pair").body()).isNotEmpty();
        assertThatThrownBy(() -> new TeamPost.Option("a", "half \ud800 pair"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TeamPost.Revisit(
                        UUID.randomUUID(), UUID.randomUUID(), TeamPost.Conclusion.TRADE_OFF, "a\0b", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        for (int options : new int[] {1, 4}) {
            assertThatThrownBy(() -> choice(options, 0)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static void refused(TeamMessageKind kind, TeamPost.Content content, TeamPost.Source... sources) {
        assertThatThrownBy(() -> post(kind, content, sources)).isInstanceOf(IllegalArgumentException.class);
    }

    private static TeamPost post(TeamMessageKind kind, TeamPost.Content content, TeamPost.Source... sources) {
        return new TeamPost(
                1, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), kind, content, List.of(sources));
    }

    private static TeamPost.Composed text(String body) {
        return new TeamPost.Composed(body, null, List.of());
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, boolean cited) {
        return new TeamPost.Source(ordinal, kind, UUID.randomUUID(), "1", Instant.EPOCH, cited, null);
    }

    private static TeamPost.Choice choice(int options, int citation) {
        return new TeamPost.Choice(
                UUID.randomUUID(),
                1,
                "key:problem-1",
                IntStream.range(0, options)
                        .mapToObj(number -> new TeamPost.Option("o" + number, "Keep it"))
                        .toList(),
                List.of(citation));
    }

    private static TeamPost.Revisit revisit(int citation) {
        return new TeamPost.Revisit(
                UUID.randomUUID(),
                UUID.randomUUID(),
                TeamPost.Conclusion.STILL_UNCERTAIN,
                "The route is still unverified",
                List.of(citation));
    }
}
