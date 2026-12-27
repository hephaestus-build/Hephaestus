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
import org.junit.jupiter.api.Test;

class TeamPostTest extends BaseUnitTest {

    private static final TeamPost.Source CITED = source(0, TeamMessageSourceKind.RESULT, true);
    private static final TeamPost.NotComposed SILENT = new TeamPost.NotComposed();

    @Test
    void shouldBuildFeedbackAndTheLineWithoutContent() {
        var feedback = text("Look at the label");
        post(feedback, CITED);
        post(SILENT);
    }

    @Test
    void shouldNotBuildAPostThatNoDiscussionMayHold() {
        refused(SILENT, CITED);
        refused(text("Look"));
        refused(text("Look"), source(0, TeamMessageSourceKind.RESULT, false));
        refused(text("Look"), CITED, source(0, TeamMessageSourceKind.VERSION, false));
    }

    @Test
    void shouldNotBuildABodyThatTheDatabaseWouldChange() {
        for (String body : List.of("", " \n", "a\0b", "half \ud800 pair")) {
            assertThatThrownBy(() -> text(body)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(text("whole 😀 pair").body()).isNotEmpty();
    }

    private static void refused(TeamPost.Content content, TeamPost.Source... sources) {
        assertThatThrownBy(() -> post(content, sources)).isInstanceOf(IllegalArgumentException.class);
    }

    private static TeamPost post(TeamPost.Content content, TeamPost.Source... sources) {
        return new TeamPost(
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TeamMessageKind.REVIEW_FEEDBACK,
                content,
                List.of(sources));
    }

    private static TeamPost.Composed text(String body) {
        return new TeamPost.Composed(body);
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, boolean cited) {
        return new TeamPost.Source(ordinal, kind, UUID.randomUUID(), "1", Instant.EPOCH, cited, null);
    }
}
